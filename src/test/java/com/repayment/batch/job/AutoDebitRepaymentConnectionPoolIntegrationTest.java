package com.repayment.batch.job;

import com.repayment.TestcontainersConfig;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * 병렬 수 4에 커넥션 풀을 병렬 수 + 1인 5개로 두어도 커넥션 대기로 멈추지 않는지 검증한다.
 * 커넥션 대기 시간을 2초로 줄여, 커넥션이 모자라면 기본 30초를 기다리지 않고 바로 실패하게 한다.
 * 상환이 트랜잭션을 스스로 커밋하므로 @Transactional로 롤백할 수 없다. 테스트마다 행을 지운다.
 */
@SpringBatchTest
@SpringBootTest
@Import({TestcontainersConfig.class, FixedClockConfig.class})
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "auto-debit-repayment.partition-count=4",
        "spring.datasource.hikari.maximum-pool-size=5",
        "spring.datasource.hikari.connection-timeout=2000"
})
@DisplayName("병렬 수 4, 커넥션 풀 5인 자동 이체 상환 Job")
class AutoDebitRepaymentConnectionPoolIntegrationTest {

    private static final LocalDate TODAY = FixedClockConfig.NOW.toLocalDate();
    private static final String SUCCESS = "0000";

    @Autowired
    private JobLauncherTestUtils jobLauncherTestUtils;

    @Autowired
    private Job autoDebitRepaymentJob;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private FirmbankingClient firmbankingClient;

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
        insertTargetLoans(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L);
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
    @DisplayName("출금 대상 대출 1~8의 이체가 성공할 때")
    class 이체_성공 {

        @Test
        @DisplayName("Job을 실행하면 커넥션 대기로 멈추지 않고 완료되어 대출 1~8을 모두 상환한다")
        void 커넥션_풀이_병렬_수_더하기_1이면_멈추지_않는다() throws Exception {
            // when
            JobExecution execution = jobLauncherTestUtils.launchJob(jobParameters());

            // then
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(jdbcTemplate.queryForList("SELECT loan_account_id FROM repayment ORDER BY loan_account_id",
                    Long.class)).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L);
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
