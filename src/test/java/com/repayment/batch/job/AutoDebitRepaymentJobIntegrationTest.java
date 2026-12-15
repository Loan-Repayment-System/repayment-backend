package com.repayment.batch.job;

import com.repayment.TestcontainersConfig;
import com.repayment.batch.launcher.AutoDebitRepaymentJobRunner;
import com.repayment.domain.repayment.dto.response.AutoDebitRepaymentRunResponse;
import com.repayment.domain.repayment.client.FirmbankingClient;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAbortedException;
import com.repayment.domain.repayment.service.RepayableAmountService;
import com.repayment.domain.repayment.service.RepaymentService;
import com.repayment.global.code.AutoDebitAgreementStatus;
import com.repayment.global.code.AutoDebitRepaymentFailureReason;
import com.repayment.global.code.AutoDebitRepaymentSkipReason;
import com.repayment.global.code.LoanJudgmentStatus;
import com.repayment.global.code.RepaymentChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.test.JobLauncherTestUtils;
import org.springframework.batch.test.context.SpringBatchTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.CannotCreateTransactionException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willCallRealMethod;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;

/**
 * 약정·판정에 따라 어떤 대출을 자동 상환으로 상환하는지 검증한다.
 * 펌뱅킹 클라이언트는 목으로 바꾸고, 집금 요청이 클라이언트까지 왔으면 펌뱅킹은 이체를 끝낸 것으로 본다.
 * 상환이 트랜잭션을 스스로 커밋하므로 @Transactional로 롤백할 수 없다. 테스트마다 행을 지운다.
 */
@SpringBatchTest
@SpringBootTest
@Import({TestcontainersConfig.class, FixedClockConfig.class})
@ActiveProfiles("test")
@DisplayName("자동 이체 상환 Job")
class AutoDebitRepaymentJobIntegrationTest {

    private static final LocalDate TODAY = FixedClockConfig.NOW.toLocalDate();
    private static final String SUCCESS = "0000";
    private static final String INSUFFICIENT_BALANCE = "B003";
    // 1회차 원금 977,289 + 이자 50,000
    private static final BigDecimal FIRST_INSTALLMENT = new BigDecimal("1027289");
    private static final int COMPLETED = 3;
    private static final int FAILED = 4;

    @Autowired
    private JobLauncherTestUtils jobLauncherTestUtils;

    @Autowired
    private Job autoDebitRepaymentJob;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AutoDebitRepaymentJobRunner autoDebitRepaymentJobRunner;

    @Autowired
    private JobExplorer jobExplorer;

    @MockitoBean
    private FirmbankingClient firmbankingClient;

    @MockitoSpyBean
    private RepayableAmountService repayableAmountService;

    @MockitoSpyBean
    private RepaymentService repaymentService;

    @BeforeEach
    void setUp() {
        // Job이 여러 개라 JobLauncherTestUtils가 실행할 Job을 스스로 고르지 못한다.
        jobLauncherTestUtils.setJob(autoDebitRepaymentJob);
        jdbcTemplate.update("INSERT INTO member (member_id, login_id, password, name) "
                + "VALUES (1, 'kimcs', 'password', '김철수')");
        jdbcTemplate.update("INSERT INTO loan_product (loan_product_id, interest_type_id, repayment_method_id, name, "
                + "additional_rate) VALUES (1, 1, 2, '고정금리 원리금균등', 2.00000)");
        jdbcTemplate.update("INSERT INTO daily_closing (business_date, daily_closing_status_id, started_at, "
                + "finished_at) VALUES ('2026-10-17', 2, '2026-10-17 00:00:00', '2026-10-17 00:01:00')");
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM auto_debit_repayment_job_failure");
        jdbcTemplate.update("DELETE FROM auto_debit_repayment_skipped_loan");
        jdbcTemplate.update("DELETE FROM repayment_allocation");
        jdbcTemplate.update("DELETE FROM repayment");
        jdbcTemplate.update("DELETE FROM collection_request");
        jdbcTemplate.update("DELETE FROM loan_status_judgment");
        jdbcTemplate.update("DELETE FROM auto_debit_agreement");
        jdbcTemplate.update("DELETE FROM repayment_schedule");
        jdbcTemplate.update("DELETE FROM loan_account");
        jdbcTemplate.update("DELETE FROM loan_contract");
        jdbcTemplate.update("DELETE FROM loan_product");
        jdbcTemplate.update("DELETE FROM member");
        jdbcTemplate.update("DELETE FROM daily_closing");
        jdbcTemplate.update("DELETE FROM telegram_no_sequence");
    }

    @Nested
    @DisplayName("약정이 사용 중이고 10/17이 약정 기간 안이며 1회차 1,027,289원이 납부 기한 도래일 때")
    class 대상_대출 {

        @Test
        @DisplayName("Job을 실행하면 자동 상환 집금 요청 1건이 상환 완료로 남고 납부 기록 1건이 생긴다")
        void 갚을_금액_전액을_자동_상환으로_상환한다() throws Exception {
            // given
            insertLoanWithFirstInstallmentDue(1L, "200-000-000001");
            insertAgreement(1L, AutoDebitAgreementStatus.ACTIVE, "2026-10-01", null);
            givenResponseCode(SUCCESS);

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(jdbcTemplate.queryForList("SELECT repayment_channel_id FROM collection_request", Integer.class))
                    .containsExactly(RepaymentChannel.AUTO.getId());
            assertThat(findRequestStatusIds()).containsExactly(COMPLETED);
            assertThat(jdbcTemplate.queryForObject("SELECT amount FROM collection_request", BigDecimal.class))
                    .isEqualByComparingTo(FIRST_INSTALLMENT);
            assertThat(countRepayments()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("1회차가 납부 기한 도래이지만 대상이 아닐 때")
    class 대상_아님 {

        @Test
        @DisplayName("약정이 정지면 집금 요청을 보내지 않는다")
        void 약정이_정지면_상환하지_않는다() throws Exception {
            // given
            insertLoanWithFirstInstallmentDue(1L, "200-000-000001");
            insertAgreement(1L, AutoDebitAgreementStatus.SUSPENDED, "2026-10-01", null);

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(countCollectionRequests()).isZero();
        }

        @Test
        @DisplayName("약정이 해지면 집금 요청을 보내지 않는다")
        void 약정이_해지면_상환하지_않는다() throws Exception {
            // given
            insertLoanWithFirstInstallmentDue(1L, "200-000-000001");
            insertAgreement(1L, AutoDebitAgreementStatus.TERMINATED, "2026-10-01", null);

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(countCollectionRequests()).isZero();
        }

        @Test
        @DisplayName("약정 시작일이 10/17 뒤인 10/18이면 집금 요청을 보내지 않는다")
        void 약정_시작_전이면_상환하지_않는다() throws Exception {
            // given
            insertLoanWithFirstInstallmentDue(1L, "200-000-000001");
            insertAgreement(1L, AutoDebitAgreementStatus.ACTIVE, "2026-10-18", null);

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(countCollectionRequests()).isZero();
        }

        @Test
        @DisplayName("약정 종료일이 10/17 전인 10/16이면 집금 요청을 보내지 않는다")
        void 약정_종료_뒤면_상환하지_않는다() throws Exception {
            // given
            insertLoanWithFirstInstallmentDue(1L, "200-000-000001");
            insertAgreement(1L, AutoDebitAgreementStatus.ACTIVE, "2026-10-01", "2026-10-16");

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(countCollectionRequests()).isZero();
        }

        @Test
        @DisplayName("약정이 없으면 집금 요청을 보내지 않는다")
        void 약정이_없으면_상환하지_않는다() throws Exception {
            // given
            insertLoanWithFirstInstallmentDue(1L, "200-000-000001");

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(countCollectionRequests()).isZero();
        }

        @Test
        @DisplayName("약정이 사용 중이어도 가장 최근 판정이 완제면 집금 요청을 보내지 않는다")
        void 완제면_상환하지_않는다() throws Exception {
            // given
            insertLoanWithFirstInstallmentDue(1L, "200-000-000001");
            insertAgreement(1L, AutoDebitAgreementStatus.ACTIVE, "2026-10-01", null);
            jdbcTemplate.update("INSERT INTO loan_status_judgment (loan_account_id, business_date, "
                    + "loan_judgment_status_id) VALUES (1, '2026-10-16', ?)", LoanJudgmentStatus.PAID_OFF.getId());

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(countCollectionRequests()).isZero();
        }
    }

    @Nested
    @DisplayName("대상 대출 2건 중 1건의 상환 계좌 잔액이 모자랄 때")
    class 일부_거절 {

        // 요구사항 9: 한 대출이 실패해도 나머지 대출은 계속 처리한다
        @Test
        @DisplayName("대출 1이 잔액 부족으로 거절되어도 Job은 완료되고 대출 2는 상환 완료로 남는다")
        void 거절된_대출을_넘기고_나머지를_상환한다() throws Exception {
            // given
            insertLoanWithFirstInstallmentDue(1L, "200-000-000001");
            insertLoanWithFirstInstallmentDue(2L, "200-000-000002");
            insertAgreement(1L, AutoDebitAgreementStatus.ACTIVE, "2026-10-01", null);
            insertAgreement(2L, AutoDebitAgreementStatus.ACTIVE, "2026-10-01", null);
            given(firmbankingClient.requestCollection(any(), anyInt(), anyString(), eq("200-000-000001"), any()))
                    .willReturn(INSUFFICIENT_BALANCE);
            given(firmbankingClient.requestCollection(any(), anyInt(), anyString(), eq("200-000-000002"), any()))
                    .willReturn(SUCCESS);

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(jdbcTemplate.queryForList("SELECT collection_request_status_id FROM collection_request "
                    + "ORDER BY loan_account_id", Integer.class))
                    .containsExactly(FAILED, COMPLETED);
            assertThat(countRepayments()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("대출 1·2·3의 1회차가 납부 기한 도래이고 대출 2의 갚을 금액 계산이 DB 일시 오류로 실패할 때")
    class 계산_DB_일시_오류 {

        @BeforeEach
        void setUp() {
            insertTargetLoans(1L, 2L, 3L);
            givenResponseCode(SUCCESS);
        }

        // 실패 대처 case 2
        @Test
        @DisplayName("1번 실패한 뒤 성공하면 대출 2를 다시 계산하고, 대출 1·2·3을 1번씩 상환해 Job이 완료되며 Job 실패를 남기지 않는다")
        void 다시_계산해_모두_상환한다() throws Exception {
            // given
            willThrow(connectionFailure()).willCallRealMethod()
                    .given(repayableAmountService).calculate(eq(2L), any());

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(findRequestedLoanAccountIds()).containsExactly(1L, 2L, 3L);
            assertThat(countRepayments()).isEqualTo(3);
            assertThat(findJobFailures()).isEmpty();
        }

        // 실패 대처 case 2
        @Test
        @DisplayName("상한 3번 모두 실패하면 skip하지 않고 Job이 실패하며, 같은 chunk의 대출 1·2·3을 상환하지 않고 이 실행을 갚을 금액 계산 중 DB 오류로 남긴다")
        void 재시도를_소진하면_Job이_실패한다() throws Exception {
            // given
            willThrow(connectionFailure()).given(repayableAmountService).calculate(eq(2L), any());

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
            then(repayableAmountService).should(times(3)).calculate(eq(2L), any());
            assertThat(processSkipCount(execution)).isZero();
            assertThat(countCollectionRequests()).isZero();
            assertThat(findJobFailures())
                    .extracting(row -> row.get("batch_job_execution_id"), row -> row.get("failure_reason_id"))
                    .containsExactly(tuple(execution.getId(),
                            AutoDebitRepaymentFailureReason.REPAYABLE_AMOUNT_DB_ERROR.getId()));
        }
    }

    @Nested
    @DisplayName("대출 1·2·3의 1회차가 납부 기한 도래이고 대출 2의 판정과 기록이 맞지 않을 때")
    class 데이터_불일치 {

        @BeforeEach
        void setUp() {
            insertTargetLoans(1L, 2L, 3L);
            givenResponseCode(SUCCESS);
        }

        // 실패 대처 case 2
        @Test
        @DisplayName("판정이 기한이익상실인데 기한이익상실 기록이 없으면 대출 2만 skip하고 대출 1·3을 상환해 Job이 완료된다")
        void 기한이익상실_기록이_없으면_그_대출만_skip한다() throws Exception {
            // given
            insertJudgment(2L, LoanJudgmentStatus.INSTALLMENT_ACCELERATION);

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(processSkipCount(execution)).isEqualTo(1);
            assertThat(findRequestedLoanAccountIds()).containsExactly(1L, 3L);
            assertThat(countRepayments()).isEqualTo(2);
        }

        @Test
        @DisplayName("판정이 기한이익상실인데 기한이익상실 기록이 없으면 대출 2를 (이 실행, 10/17, 대출 데이터 불일치)로 건너뛴 대출에 1행 남긴다")
        void skip한_대출을_건너뛴_대출로_남긴다() throws Exception {
            // given
            insertJudgment(2L, LoanJudgmentStatus.INSTALLMENT_ACCELERATION);

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(findSkippedLoans())
                    .extracting(row -> row.get("batch_job_execution_id"), row -> row.get("business_date"),
                            row -> row.get("loan_account_id"), row -> row.get("skip_reason_id"))
                    .containsExactly(tuple(execution.getId(), TODAY, 2L,
                            AutoDebitRepaymentSkipReason.LOAN_DATA_INCONSISTENCY.getId()));
        }

        // 실패 대처 case 2
        @Test
        @DisplayName("판정이 만기 경과인데 만기 경과 기록이 없으면 대출 2만 skip하고 대출 1·3을 상환해 Job이 완료된다")
        void 만기_경과_기록이_없으면_그_대출만_skip한다() throws Exception {
            // given
            insertJudgment(2L, LoanJudgmentStatus.MATURITY_OVERDUE);

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(processSkipCount(execution)).isEqualTo(1);
            assertThat(findRequestedLoanAccountIds()).containsExactly(1L, 3L);
            assertThat(countRepayments()).isEqualTo(2);
        }
    }

    @Nested
    @DisplayName("판정이 기한이익상실인데 기한이익상실 기록이 없는 대출이 skip limit 100을 넘는 101건일 때")
    class 데이터_불일치_skip_limit_초과 {

        // 실패 대처 case 2
        @Test
        @DisplayName("Job이 실패하고 이 실행을 대출 데이터 불일치 초과로 남긴다")
        void Job이_실패한다() throws Exception {
            // given
            LongStream.rangeClosed(1, 101).forEach(loanAccountId -> {
                insertLoanAccount(loanAccountId);
                insertAgreement(loanAccountId, AutoDebitAgreementStatus.ACTIVE, "2026-10-01", null);
                insertJudgment(loanAccountId, LoanJudgmentStatus.INSTALLMENT_ACCELERATION);
            });

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
            assertThat(countCollectionRequests()).isZero();
            assertThat(findJobFailures())
                    .extracting(row -> row.get("batch_job_execution_id"), row -> row.get("failure_reason_id"))
                    .containsExactly(tuple(execution.getId(),
                            AutoDebitRepaymentFailureReason.DATA_INCONSISTENCY_LIMIT_EXCEEDED.getId()));
        }
    }

    @Nested
    @DisplayName("대출 1·2·3의 1회차가 납부 기한 도래이고 대출 2의 갚을 금액 계산이 데이터 불일치 밖의 예외로 실패할 때")
    class 그_밖의_예외 {

        // 실패 대처 case 2
        @Test
        @DisplayName("코드 id가 없는 IllegalArgumentException이면 skip하지 않고 Job이 실패하며, 이 실행을 코드와 DB 불일치로 남긴다")
        void skip하지_않고_Job이_실패한다() throws Exception {
            // given
            insertTargetLoans(1L, 2L, 3L);
            givenResponseCode(SUCCESS);
            willThrow(new IllegalArgumentException("LoanJudgmentStatus에 id 99인 코드가 없습니다."))
                    .given(repayableAmountService).calculate(eq(2L), any());

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
            assertThat(processSkipCount(execution)).isZero();
            assertThat(countCollectionRequests()).isZero();
            assertThat(findJobFailures())
                    .extracting(row -> row.get("batch_job_execution_id"), row -> row.get("failure_reason_id"))
                    .containsExactly(tuple(execution.getId(), AutoDebitRepaymentFailureReason.CODE_DATA_MISMATCH.getId()));
        }
    }

    @Nested
    @DisplayName("대상 대출 1건의 상환이 다시 시도하고도 커넥션 획득 실패로 끝날 때")
    class 상환_DB_장애 {

        // 실패 대처 case 3
        @Test
        @DisplayName("Writer가 중단 예외를 던지면 Job이 실패하고, chunk를 다시 쓰지 않아 상환은 정확히 1번 부르며, 이 실행을 집금 요청 저장 실패로 남긴다")
        void chunk를_다시_쓰지_않고_Job이_실패한다() throws Exception {
            // given
            insertLoanWithFirstInstallmentDue(1L, "200-000-000001");
            insertAgreement(1L, AutoDebitAgreementStatus.ACTIVE, "2026-10-01", null);
            willThrow(new CannotCreateTransactionException("connection"))
                    .given(repaymentService).repay(eq(1L), any(), eq(RepaymentChannel.AUTO));

            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
            // Spring Batch가 Writer 예외를 ExhaustedRetryException으로 감싸 Step 실패 원인으로 남긴다.
            assertThat(execution.getAllFailureExceptions())
                    .anySatisfy(e -> assertThat(e).hasCauseInstanceOf(AutoDebitRepaymentAbortedException.class));
            then(repaymentService).should(times(1)).repay(eq(1L), any(), eq(RepaymentChannel.AUTO));
            assertThat(findJobFailures())
                    .extracting(row -> row.get("batch_job_execution_id"), row -> row.get("failure_reason_id"))
                    .containsExactly(tuple(execution.getId(),
                            AutoDebitRepaymentFailureReason.COLLECTION_REQUEST_SAVE_FAILED.getId()));
        }
    }

    @Nested
    @DisplayName("대출 1~150 중 대출 120의 갚을 금액 계산이 3번 모두 DB 일시 오류라 첫 실행이 실패한 뒤 계산이 정상으로 돌아왔을 때")
    class 두_번째_chunk에서_멈춘_뒤_재시작 {

        private JobExecution failed;

        @BeforeEach
        void setUp() throws Exception {
            insertTargetLoans(LongStream.rangeClosed(1, 150).toArray());
            givenResponseCode(SUCCESS);
            willThrow(connectionFailure()).given(repayableAmountService).calculate(eq(120L), any());
            failed = jobLauncherTestUtils.launchJob(jobParameters());
            willCallRealMethod().given(repayableAmountService).calculate(eq(120L), any());
        }

        @Test
        @DisplayName("재시작하면 완료되고, 처리를 마친 대출 1~100은 다시 읽지 않고 101~150의 50개만 읽어 대출 1~150을 1번씩 상환한다")
        void 멈춘_chunk부터_이어_간다() {
            // given
            assertThat(failed.getStatus()).isEqualTo(BatchStatus.FAILED);
            assertThat(countRepayments()).isEqualTo(100);

            // when
            AutoDebitRepaymentRunResponse result = autoDebitRepaymentJobRunner.restartManually(failed.getId());

            // then
            assertThat(latestStatusOf(failed)).isEqualTo(BatchStatus.COMPLETED);
            assertThat(result.getReadCount()).isEqualTo(50);
            assertThat(countRepayments()).isEqualTo(150);
            assertThat(countRequestedLoans()).isEqualTo(150);
        }

        @Test
        @DisplayName("재시작하면 첫 실행의 Job 실패 기록에 해결 일시와 '재시작 완료 jobExecutionId={재시작 ID}'가 채워진다")
        void Job_실패_기록을_해결_표시한다() {
            // when
            autoDebitRepaymentJobRunner.restartManually(failed.getId());

            // then
            Map<String, Object> row = jdbcTemplate.queryForMap("SELECT resolved_at, resolution_note "
                    + "FROM auto_debit_repayment_job_failure WHERE batch_job_execution_id = ?", failed.getId());
            assertThat(row.get("resolved_at")).isNotNull();
            assertThat(row.get("resolution_note"))
                    .isEqualTo("재시작 완료 jobExecutionId=" + latestExecutionIdOf(failed));
        }
    }

    @Nested
    @DisplayName("대출 1·2·3 중 대출 2의 상환이 커넥션 획득 실패라 대출 1만 상환하고 첫 실행이 실패한 뒤 상환이 정상으로 돌아왔을 때")
    class chunk_중간에_멈춘_뒤_재시작 {

        @Test
        @DisplayName("재시작하면 완료되고, 대출 1·2·3을 다시 읽지만 대출 1은 갚을 금액이 0원이라 대출 2·3만 출금해 펌뱅킹 집금 요청은 두 실행 합쳐 3번이다")
        void 이미_상환한_대출은_다시_출금하지_않는다() throws Exception {
            // given
            insertTargetLoans(1L, 2L, 3L);
            givenResponseCode(SUCCESS);
            willThrow(new CannotCreateTransactionException("connection"))
                    .given(repaymentService).repay(eq(2L), any(), eq(RepaymentChannel.AUTO));
            JobExecution failed = jobLauncherTestUtils.launchJob(jobParameters());
            assertThat(failed.getStatus()).isEqualTo(BatchStatus.FAILED);
            assertThat(findRequestedLoanAccountIds()).containsExactly(1L);
            willCallRealMethod().given(repaymentService).repay(eq(2L), any(), eq(RepaymentChannel.AUTO));

            // when
            AutoDebitRepaymentRunResponse result = autoDebitRepaymentJobRunner.restartManually(failed.getId());

            // then
            assertThat(latestStatusOf(failed)).isEqualTo(BatchStatus.COMPLETED);
            assertThat(result.getReadCount()).isEqualTo(3);
            assertThat(result.getAttemptedCount()).isEqualTo(2);
            then(firmbankingClient).should(times(3))
                    .requestCollection(any(), anyInt(), anyString(), anyString(), any());
            assertThat(findRequestedLoanAccountIds()).containsExactly(1L, 2L, 3L);
            assertThat(countRepayments()).isEqualTo(3);
        }
    }

    private JobParameters jobParameters() {
        return new JobParametersBuilder()
                .addLocalDate("businessDate", TODAY)
                .addLocalDateTime("requestedAt", LocalDateTime.now())
                .toJobParameters();
    }

    private void givenResponseCode(String responseCode) {
        given(firmbankingClient.requestCollection(any(), anyInt(), anyString(), anyString(), any()))
                .willReturn(responseCode);
    }

    private void insertAgreement(long loanAccountId, AutoDebitAgreementStatus status, String startDate,
                                 String endDate) {
        jdbcTemplate.update("INSERT INTO auto_debit_agreement (loan_account_id, auto_debit_agreement_status_id, "
                + "start_date, end_date) VALUES (?, ?, ?, ?)", loanAccountId, status.getId(), startDate, endDate);
    }

    // 약정이 사용 중이고 1회차가 납부 기한 도래인 대출들
    private void insertTargetLoans(long... loanAccountIds) {
        for (long loanAccountId : loanAccountIds) {
            insertLoanWithFirstInstallmentDue(loanAccountId, String.format("200-000-%06d", loanAccountId));
            insertAgreement(loanAccountId, AutoDebitAgreementStatus.ACTIVE, "2026-10-01", null);
        }
    }

    private void insertJudgment(long loanAccountId, LoanJudgmentStatus status) {
        jdbcTemplate.update("INSERT INTO loan_status_judgment (loan_account_id, business_date, "
                + "loan_judgment_status_id) VALUES (?, '2026-10-16', ?)", loanAccountId, status.getId());
    }

    // 2026-09-17 계약, 원금 12,000,000원, 12회 원리금균등. 1회차(10/17)만 확정되어 납부 기한 도래다.
    private void insertLoanWithFirstInstallmentDue(long loanAccountId, String repaymentAccountNo) {
        insertLoanAccount(loanAccountId, repaymentAccountNo);
        jdbcTemplate.update("INSERT INTO repayment_schedule (loan_account_id, installment_no, "
                + "repayment_schedule_status_id, scheduled_date, scheduled_principal, scheduled_interest, "
                + "applied_base_rate, applied_additional_rate, confirmed_at) "
                + "VALUES (?, 1, 2, '2026-10-17', 977289, 50000, 3.00000, 2.00000, '2026-10-17 00:00:30')",
                loanAccountId);
        jdbcTemplate.update("INSERT INTO repayment_schedule (loan_account_id, installment_no, "
                + "repayment_schedule_status_id, scheduled_date) "
                + "WITH RECURSIVE installment (installment_no) AS ("
                + "    SELECT 2 UNION ALL SELECT installment_no + 1 FROM installment WHERE installment_no < 12) "
                + "SELECT ?, installment_no, 1, DATE_ADD('2026-09-17', INTERVAL installment_no MONTH) "
                + "FROM installment", loanAccountId);
    }

    // 상환 계획 없이 계약과 대출 계좌만 넣는다.
    private void insertLoanAccount(long loanAccountId) {
        insertLoanAccount(loanAccountId, String.format("200-000-%06d", loanAccountId));
    }

    private void insertLoanAccount(long loanAccountId, String repaymentAccountNo) {
        jdbcTemplate.update("INSERT INTO loan_contract (loan_contract_id, loan_product_id, member_id, contract_date, "
                + "maturity_date, contract_principal, contract_additional_rate, contract_base_rate, "
                + "total_installments) VALUES (?, 1, 1, '2026-09-17', '2027-09-17', 12000000, 2.00000, 3.00000, 12)",
                loanAccountId);
        jdbcTemplate.update("INSERT INTO loan_account (loan_account_id, loan_contract_id, repayment_bank_code, "
                + "repayment_account_no, account_no, loan_status_id, loan_principal_balance, monthly_payment_day) "
                + "VALUES (?, ?, '999', ?, ?, 1, 12000000, 17)",
                loanAccountId, loanAccountId, repaymentAccountNo, String.format("900-000-%06d", loanAccountId));
    }

    private CannotGetJdbcConnectionException connectionFailure() {
        return new CannotGetJdbcConnectionException("커넥션 획득 실패");
    }

    // StepExecution을 돌려주는 메서드는 @SpringBatchTest가 Step 범위용 팩토리로 잘못 집으므로 건수를 바로 돌려준다.
    // 관리 Step이 파티션들의 건수를 합쳐 갖고 있다.
    private long processSkipCount(JobExecution execution) {
        return execution.getStepExecutions().stream()
                .filter(step -> step.getStepName().equals(AutoDebitRepaymentJobConfig.STEP_NAME))
                .findFirst()
                .orElseThrow()
                .getProcessSkipCount();
    }

    private List<Long> findRequestedLoanAccountIds() {
        return jdbcTemplate.queryForList("SELECT loan_account_id FROM collection_request ORDER BY loan_account_id",
                Long.class);
    }

    private List<Integer> findRequestStatusIds() {
        return jdbcTemplate.queryForList("SELECT collection_request_status_id FROM collection_request", Integer.class);
    }

    // 숫자 컬럼은 드라이버에 따라 타입이 달라 long·int로 맞춘다.
    private List<Map<String, Object>> findJobFailures() {
        return jdbcTemplate.queryForList("SELECT batch_job_execution_id, auto_debit_repayment_failure_reason_id "
                        + "FROM auto_debit_repayment_job_failure ORDER BY auto_debit_repayment_job_failure_id")
                .stream()
                .map(row -> Map.<String, Object>of(
                        "batch_job_execution_id", ((Number) row.get("batch_job_execution_id")).longValue(),
                        "failure_reason_id", ((Number) row.get("auto_debit_repayment_failure_reason_id")).intValue()))
                .toList();
    }

    private List<Map<String, Object>> findSkippedLoans() {
        return jdbcTemplate.queryForList("SELECT batch_job_execution_id, business_date, loan_account_id, "
                        + "auto_debit_repayment_skip_reason_id FROM auto_debit_repayment_skipped_loan "
                        + "ORDER BY auto_debit_repayment_skipped_loan_id")
                .stream()
                .map(row -> Map.<String, Object>of(
                        "batch_job_execution_id", ((Number) row.get("batch_job_execution_id")).longValue(),
                        "business_date", LocalDate.parse(row.get("business_date").toString()),
                        "loan_account_id", ((Number) row.get("loan_account_id")).longValue(),
                        "skip_reason_id", ((Number) row.get("auto_debit_repayment_skip_reason_id")).intValue()))
                .toList();
    }

    private int countCollectionRequests() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM collection_request", Integer.class);
    }

    private int countRequestedLoans() {
        return jdbcTemplate.queryForObject("SELECT COUNT(DISTINCT loan_account_id) FROM collection_request", Integer.class);
    }

    // 같은 JobInstance에서 가장 나중에 만든 JobExecution. 재시작했으면 재시작한 JobExecution이다.
    // JobExecution을 돌려주는 메서드는 @SpringBatchTest가 Job 범위용 팩토리로 잘못 집으므로 ID·상태를 바로 돌려준다.
    private long latestExecutionIdOf(JobExecution execution) {
        return jobExplorer.getJobExecutions(execution.getJobInstance()).stream()
                .mapToLong(JobExecution::getId)
                .max()
                .orElseThrow();
    }

    private BatchStatus latestStatusOf(JobExecution execution) {
        return jobExplorer.getJobExecution(latestExecutionIdOf(execution)).getStatus();
    }

    private int countRepayments() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM repayment", Integer.class);
    }
}
