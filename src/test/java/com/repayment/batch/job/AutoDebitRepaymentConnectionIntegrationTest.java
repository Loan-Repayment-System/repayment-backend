package com.repayment.batch.job;

import com.repayment.TestcontainersConfig;
import com.repayment.batch.job.ThreadConnectionCounterConfig.StatementConnections;
import com.repayment.domain.repayment.client.FirmbankingClient;
import com.repayment.global.code.AutoDebitAgreementStatus;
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
import org.springframework.batch.test.JobLauncherTestUtils;
import org.springframework.batch.test.context.SpringBatchTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * 자동 이체 상환이 스레드 하나에서 커넥션을 몇 개 쥐는지 검증한다.
 * chunk 안에서 트랜잭션 없이 매퍼를 부르면 커넥션이 chunk 끝까지 묶이므로, 지점마다 그 스레드가 쥔 커넥션 수를 센다.
 * 상환이 트랜잭션을 스스로 커밋하므로 @Transactional로 롤백할 수 없다. 테스트마다 행을 지운다.
 */
@SpringBatchTest
@SpringBootTest
@Import({TestcontainersConfig.class, FixedClockConfig.class, ThreadConnectionCounterConfig.class})
@ActiveProfiles("test")
@DisplayName("자동 이체 상환 Job의 스레드당 커넥션 수")
class AutoDebitRepaymentConnectionIntegrationTest {

    private static final LocalDate TODAY = FixedClockConfig.NOW.toLocalDate();
    private static final String SUCCESS = "0000";
    private static final String TELEGRAM_NO_MAPPER = "TelegramNoSequenceMapper.";

    @Autowired
    private JobLauncherTestUtils jobLauncherTestUtils;

    @Autowired
    private Job autoDebitRepaymentJob;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private FirmbankingClient firmbankingClient;

    // 이체 호출마다 그 순간 스레드가 쥔 커넥션 수
    private final List<Integer> connectionsDuringCollection = new CopyOnWriteArrayList<>();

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
        insertTargetLoans(1L, 2L, 3L);
        given(firmbankingClient.requestCollection(any(), anyInt(), anyString(), anyString(), any()))
                .willAnswer(invocation -> {
                    connectionsDuringCollection.add(ThreadConnectionCounterConfig.openConnections());
                    return SUCCESS;
                });
        ThreadConnectionCounterConfig.clearStatements();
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
    @DisplayName("출금 대상 대출 1~3의 이체가 성공할 때")
    class 이체_성공 {

        @Test
        @DisplayName("Job을 실행하면 이체 응답을 기다리는 3번 모두 스레드가 쥔 커넥션이 0개다")
        void 이체를_기다리는_동안_커넥션을_쥐지_않는다() throws Exception {
            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(connectionsDuringCollection).containsExactly(0, 0, 0);
        }

        @Test
        @DisplayName("Job을 실행하면 전문번호를 채번하는 동안 스레드가 쥔 커넥션이 TX1과 채번의 2개를 넘지 않는다")
        void 채번_중에도_커넥션은_2개를_넘지_않는다() throws Exception {
            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(ThreadConnectionCounterConfig.statements())
                    .filteredOn(statement -> statement.statementId().startsWith(TELEGRAM_NO_MAPPER))
                    .hasSize(6)
                    .extracting(StatementConnections::openConnections)
                    .allMatch(open -> open <= 2);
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
}
