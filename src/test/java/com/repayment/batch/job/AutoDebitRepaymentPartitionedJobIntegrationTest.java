package com.repayment.batch.job;

import com.repayment.TestcontainersConfig;
import com.repayment.batch.launcher.AutoDebitRepaymentJobRunner;
import com.repayment.domain.repayment.client.FirmbankingClient;
import com.repayment.domain.repayment.service.RepaymentService;
import com.repayment.global.code.AutoDebitAgreementStatus;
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
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.test.JobLauncherTestUtils;
import org.springframework.batch.test.context.SpringBatchTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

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
 * 병렬 수 2로 나눈 파티션이 대상을 빠짐·중복 없이 상환하고, 재시작하면 실패한 파티션만 다시 도는지 검증한다.
 * 상환이 트랜잭션을 스스로 커밋하므로 @Transactional로 롤백할 수 없다. 테스트마다 행을 지운다.
 */
@SpringBatchTest
@SpringBootTest
@Import({TestcontainersConfig.class, FixedClockConfig.class})
@ActiveProfiles("test")
@TestPropertySource(properties = "auto-debit-repayment.partition-count=2")
@DisplayName("병렬 수 2인 자동 이체 상환 Job")
class AutoDebitRepaymentPartitionedJobIntegrationTest {

    private static final LocalDate TODAY = FixedClockConfig.NOW.toLocalDate();
    private static final String SUCCESS = "0000";
    private static final String PARTITION0 = "autoDebitRepaymentWorkerStep:partition0";
    private static final String PARTITION1 = "autoDebitRepaymentWorkerStep:partition1";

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
        insertTargetLoans(1L, 2L, 3L, 4L);
        given(firmbankingClient.requestCollection(any(), anyInt(), anyString(), anyString(), any()))
                .willReturn(SUCCESS);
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
    @DisplayName("대출 1~4의 1회차가 납부 기한 도래일 때")
    class 대상_대출 {

        @Test
        @DisplayName("Job을 실행하면 완료되고, 파티션 2개가 2건씩 읽어 대출 1~4에 집금 요청을 1번씩 보낸다")
        void 파티션으로_나눠_빠짐과_중복_없이_상환한다() throws Exception {
            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(execution.getStepExecutions())
                    .filteredOn(step -> step.getStepName().startsWith("autoDebitRepaymentWorkerStep"))
                    .extracting(StepExecution::getStepName, StepExecution::getReadCount)
                    .containsExactlyInAnyOrder(tuple(PARTITION0, 2L), tuple(PARTITION1, 2L));
            then(firmbankingClient).should(times(4))
                    .requestCollection(any(), anyInt(), anyString(), anyString(), any());
            assertThat(findRequestedLoanAccountIds()).containsExactly(1L, 2L, 3L, 4L);
        }
    }

    @Nested
    @DisplayName("대출 1~4 중 대출 2의 상환이 커넥션 획득 실패라 첫 실행이 실패한 뒤 상환이 정상으로 돌아왔을 때")
    class 파티션_하나가_실패한_뒤_재시작 {

        @Test
        @DisplayName("재시작하면 완료되고, 실패한 partition0만 다시 돌아 두 실행 합쳐 대출 1~4에 집금 요청을 1번씩 보낸다")
        void 실패한_파티션만_다시_돈다() throws Exception {
            // given
            willThrow(new CannotCreateTransactionException("connection"))
                    .given(repaymentService).repay(eq(2L), any(), eq(RepaymentChannel.AUTO));
            JobExecution failed = jobLauncherTestUtils.launchJob(jobParameters());
            assertThat(failed.getStatus()).isEqualTo(BatchStatus.FAILED);
            assertThat(findRequestedLoanAccountIds()).containsExactly(1L, 3L);
            willCallRealMethod().given(repaymentService).repay(eq(2L), any(), eq(RepaymentChannel.AUTO));

            // when
            autoDebitRepaymentJobRunner.restartManually(failed.getId());

            // then
            assertThat(latestStatusOf(failed)).isEqualTo(BatchStatus.COMPLETED);
            assertThat(latestWorkerStepNamesOf(failed)).containsExactly(PARTITION0);
            then(firmbankingClient).should(times(4))
                    .requestCollection(any(), anyInt(), anyString(), anyString(), any());
            assertThat(findRequestedLoanAccountIds()).containsExactly(1L, 2L, 3L, 4L);
        }
    }

    private JobParameters jobParameters() {
        return new JobParametersBuilder()
                .addLocalDate("businessDate", TODAY)
                .addLocalDateTime("requestedAt", LocalDateTime.now())
                .toJobParameters();
    }

    // 약정이 사용 중이고 1회차가 납부 기한 도래인 대출들
    private void insertTargetLoans(long... loanAccountIds) {
        for (long loanAccountId : loanAccountIds) {
            insertLoanWithFirstInstallmentDue(loanAccountId);
            jdbcTemplate.update("INSERT INTO auto_debit_agreement (loan_account_id, auto_debit_agreement_status_id, "
                    + "start_date) VALUES (?, ?, '2026-10-01')", loanAccountId, AutoDebitAgreementStatus.ACTIVE.getId());
        }
    }

    // 2026-09-17 계약, 원금 12,000,000원, 12회 원리금균등. 1회차(10/17)만 확정되어 납부 기한 도래다.
    private void insertLoanWithFirstInstallmentDue(long loanAccountId) {
        jdbcTemplate.update("INSERT INTO loan_contract (loan_contract_id, loan_product_id, member_id, contract_date, "
                + "maturity_date, contract_principal, contract_additional_rate, contract_base_rate, "
                + "total_installments) VALUES (?, 1, 1, '2026-09-17', '2027-09-17', 12000000, 2.00000, 3.00000, 12)",
                loanAccountId);
        jdbcTemplate.update("INSERT INTO loan_account (loan_account_id, loan_contract_id, repayment_bank_code, "
                + "repayment_account_no, account_no, loan_status_id, loan_principal_balance, monthly_payment_day) "
                + "VALUES (?, ?, '999', ?, ?, 1, 12000000, 17)",
                loanAccountId, loanAccountId, String.format("200-000-%06d", loanAccountId),
                String.format("900-000-%06d", loanAccountId));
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

    private List<Long> findRequestedLoanAccountIds() {
        return jdbcTemplate.queryForList("SELECT loan_account_id FROM collection_request ORDER BY loan_account_id",
                Long.class);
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

    private List<String> latestWorkerStepNamesOf(JobExecution execution) {
        return jobExplorer.getJobExecution(latestExecutionIdOf(execution)).getStepExecutions().stream()
                .map(StepExecution::getStepName)
                .filter(name -> name.startsWith("autoDebitRepaymentWorkerStep"))
                .toList();
    }
}
