package com.repayment.domain.delinquency.mapper;

import com.repayment.TestcontainersConfig;
import com.repayment.domain.acceleration.mapper.AccelerationDailyChargeMapper;
import com.repayment.domain.maturity.mapper.MaturityOverdueDailyChargeMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 다 낸 연체금을 해소로 바꾸는 UPDATE가 그 대출의 행만 잠그는지 검증한다.
 * 대출 1의 해소를 커밋하지 않고 잠금을 쥔 채로, 다른 트랜잭션에서 대출 2를 해소해 기다리는지 본다.
 * 운영처럼 해소된 행이 많고 진행중 행이 적어야 MySQL이 연체 상태 인덱스를 고르므로, 대출마다 해소된 행 30개를 둔다.
 * 트랜잭션 두 개가 서로 다른 커넥션에서 데이터를 봐야 해서 @Transactional로 롤백할 수 없다. 테스트마다 행을 지운다.
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
@DisplayName("연체금 해소의 잠금 범위")
class DelinquencyResolveLockIntegrationTest {

    // repayment_schedule_status
    private static final int OVERDUE = 4;
    // delinquency_status
    private static final int IN_PROGRESS = 1;
    private static final int RESOLVED = 2;

    private static final int RESOLVED_ROWS_PER_LOAN = 30;
    private static final LocalDate FIRST_CHARGE_DATE = LocalDate.of(2026, 9, 1);

    @Autowired
    private InstallmentDelinquencyChargeMapper installmentDelinquencyChargeMapper;

    @Autowired
    private AccelerationDailyChargeMapper accelerationDailyChargeMapper;

    @Autowired
    private MaturityOverdueDailyChargeMapper maturityOverdueDailyChargeMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final CountDownLatch held = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    private long memberId;
    private long productId;
    private long firstLoanAccountId;
    private long secondLoanAccountId;

    @BeforeEach
    void setUp() {
        memberId = insert("INSERT INTO member (login_id, password, name) VALUES ('lock-test', 'pw', '테스트')");
        productId = insert("INSERT INTO loan_product (interest_type_id, repayment_method_id, name, additional_rate) "
                + "VALUES (1, 2, '테스트 상품', 1.5)");
        firstLoanAccountId = insertLoanAccount("900-000-000011");
        secondLoanAccountId = insertLoanAccount("900-000-000012");
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        // 대출 1의 트랜잭션을 롤백해 기다리던 대출 2의 트랜잭션도 끝나게 한다.
        release.countDown();
        executor.shutdown();
        executor.awaitTermination(60, TimeUnit.SECONDS);
        jdbcTemplate.update("DELETE FROM installment_delinquency_charge");
        jdbcTemplate.update("DELETE FROM acceleration_daily_charge");
        jdbcTemplate.update("DELETE FROM maturity_overdue_daily_charge");
        jdbcTemplate.update("DELETE FROM loan_acceleration");
        jdbcTemplate.update("DELETE FROM loan_maturity_overdue");
        jdbcTemplate.update("DELETE FROM repayment_schedule");
        jdbcTemplate.update("DELETE FROM loan_account");
        jdbcTemplate.update("DELETE FROM loan_contract");
        jdbcTemplate.update("DELETE FROM loan_product");
        jdbcTemplate.update("DELETE FROM member");
    }

    @Nested
    @DisplayName("대출 1·2에 다 낸 진행중 회차 연체금이 1행씩 있을 때")
    class 회차_연체금 {

        @Test
        @DisplayName("대출 1의 해소를 커밋하지 않은 동안 대출 2를 해소하면 기다리지 않고 대출 2의 행이 해소된다")
        void 다른_대출의_해소를_막지_않는다() throws InterruptedException {
            // given
            insertInstallmentCharges(firstLoanAccountId);
            long secondChargeId = insertInstallmentCharges(secondLoanAccountId);
            analyze("installment_delinquency_charge", "repayment_schedule");
            holdUncommitted(installmentDelinquencyChargeMapper::updateResolveFullyPaid);

            // when
            Future<Integer> status = resolveInNewTransaction(installmentDelinquencyChargeMapper::updateResolveFullyPaid,
                    "SELECT delinquency_status_id FROM installment_delinquency_charge "
                            + "WHERE installment_delinquency_charge_id = ?", secondChargeId);

            // then
            assertThat(status).succeedsWithin(Duration.ofSeconds(3)).isEqualTo(RESOLVED);
        }
    }

    @Nested
    @DisplayName("대출 1·2에 다 낸 진행중 기한이익상실 연체금이 1행씩 있을 때")
    class 기한이익상실_연체금 {

        @Test
        @DisplayName("대출 1의 해소를 커밋하지 않은 동안 대출 2를 해소하면 기다리지 않고 대출 2의 행이 해소된다")
        void 다른_대출의_해소를_막지_않는다() throws InterruptedException {
            // given
            insertAccelerationCharges(firstLoanAccountId);
            long secondChargeId = insertAccelerationCharges(secondLoanAccountId);
            analyze("acceleration_daily_charge", "loan_acceleration");
            holdUncommitted(accelerationDailyChargeMapper::updateResolveFullyPaid);

            // when
            Future<Integer> status = resolveInNewTransaction(accelerationDailyChargeMapper::updateResolveFullyPaid,
                    "SELECT delinquency_status_id FROM acceleration_daily_charge "
                            + "WHERE acceleration_daily_charge_id = ?", secondChargeId);

            // then
            assertThat(status).succeedsWithin(Duration.ofSeconds(3)).isEqualTo(RESOLVED);
        }
    }

    @Nested
    @DisplayName("대출 1·2에 다 낸 진행중 만기 경과 연체금이 1행씩 있을 때")
    class 만기_경과_연체금 {

        @Test
        @DisplayName("대출 1의 해소를 커밋하지 않은 동안 대출 2를 해소하면 기다리지 않고 대출 2의 행이 해소된다")
        void 다른_대출의_해소를_막지_않는다() throws InterruptedException {
            // given
            insertMaturityOverdueCharges(firstLoanAccountId);
            long secondChargeId = insertMaturityOverdueCharges(secondLoanAccountId);
            analyze("maturity_overdue_daily_charge", "loan_maturity_overdue");
            holdUncommitted(maturityOverdueDailyChargeMapper::updateResolveFullyPaid);

            // when
            Future<Integer> status = resolveInNewTransaction(maturityOverdueDailyChargeMapper::updateResolveFullyPaid,
                    "SELECT delinquency_status_id FROM maturity_overdue_daily_charge "
                            + "WHERE maturity_overdue_daily_charge_id = ?", secondChargeId);

            // then
            assertThat(status).succeedsWithin(Duration.ofSeconds(3)).isEqualTo(RESOLVED);
        }
    }

    // 대출 1을 해소하고 커밋하지 않은 채 잠금을 쥐고 기다린다. 테스트가 끝나면 롤백한다.
    private void holdUncommitted(LongConsumer resolve) throws InterruptedException {
        executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
            resolve.accept(firstLoanAccountId);
            held.countDown();
            awaitRelease();
            status.setRollbackOnly();
        }));
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
    }

    // 다른 트랜잭션에서 대출 2를 해소하고, 롤백하기 전에 그 행의 상태를 읽는다.
    private Future<Integer> resolveInNewTransaction(LongConsumer resolve, String statusSql, long chargeId) {
        return executor.submit(() -> transactionTemplate.execute(status -> {
            resolve.accept(secondLoanAccountId);
            status.setRollbackOnly();
            return jdbcTemplate.queryForObject(statusSql, Integer.class, chargeId);
        }));
    }

    private void awaitRelease() {
        try {
            release.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // 12회차 중 1회차에 해소된 행 30개와 다 낸 진행중 행 1개. 진행중 행 ID를 돌려준다.
    private long insertInstallmentCharges(long loanAccountId) {
        long firstScheduleId = 0;
        for (int installmentNo = 1; installmentNo <= 12; installmentNo++) {
            long scheduleId = insert("INSERT INTO repayment_schedule (loan_account_id, installment_no, "
                    + "repayment_schedule_status_id, scheduled_date, scheduled_principal, scheduled_interest, "
                    + "applied_base_rate, applied_additional_rate, confirmed_at) "
                    + "VALUES (?, ?, ?, '2026-09-10', 800000, 50000, 4.5, 1.5, NOW())",
                    loanAccountId, installmentNo, OVERDUE);
            if (installmentNo == 1) {
                firstScheduleId = scheduleId;
            }
        }
        return insertChargeRows("installment_delinquency_charge", "repayment_schedule_id", firstScheduleId);
    }

    // 기한이익상실 1행에 해소된 하루 행 30개와 다 낸 진행중 하루 행 1개. 진행중 행 ID를 돌려준다.
    private long insertAccelerationCharges(long loanAccountId) {
        long accelerationId = insert("INSERT INTO loan_acceleration (loan_account_id, converted_date, "
                + "applied_base_rate, applied_additional_rate, carried_interest, carried_overdue_principal, "
                + "carried_delinquency_charge) VALUES (?, '2026-08-31', 4.5, 1.5, 0, 0, 0)", loanAccountId);
        return insertChargeRows("acceleration_daily_charge", "loan_acceleration_id", accelerationId);
    }

    // 만기 경과 1행에 해소된 하루 행 30개와 다 낸 진행중 하루 행 1개. 진행중 행 ID를 돌려준다.
    private long insertMaturityOverdueCharges(long loanAccountId) {
        long maturityOverdueId = insert("INSERT INTO loan_maturity_overdue (loan_account_id, converted_date, "
                + "applied_base_rate, applied_additional_rate, carried_interest, carried_delinquency_charge) "
                + "VALUES (?, '2026-08-31', 4.5, 1.5, 0, 0)", loanAccountId);
        return insertChargeRows("maturity_overdue_daily_charge", "loan_maturity_overdue_id", maturityOverdueId);
    }

    private long insertChargeRows(String chargeTable, String parentIdColumn, long parentId) {
        String sql = "INSERT INTO " + chargeTable + " (" + parentIdColumn + ", charge_date, loan_judgment_status_id, "
                + "delinquency_target_amount, delinquency_rate, delinquency_charge, paid_delinquency_charge, "
                + "delinquency_status_id) VALUES (?, ?, 21, 830000, 9, 204, 204, ?)";
        for (int day = 0; day < RESOLVED_ROWS_PER_LOAN; day++) {
            jdbcTemplate.update(sql, parentId, FIRST_CHARGE_DATE.plusDays(day), RESOLVED);
        }
        jdbcTemplate.update(sql, parentId, FIRST_CHARGE_DATE.plusDays(RESOLVED_ROWS_PER_LOAN), IN_PROGRESS);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    // 넣은 행 수를 통계에 반영해, 운영처럼 진행중 행이 적다는 것을 MySQL이 알게 한다.
    private void analyze(String... tables) {
        jdbcTemplate.execute("ANALYZE TABLE " + String.join(", ", tables));
    }

    // loan_account는 계약당 1개라 대출마다 계약을 만든다
    private long insertLoanAccount(String accountNo) {
        long contractId = insert("INSERT INTO loan_contract (loan_product_id, member_id, contract_date, maturity_date, "
                + "contract_principal, contract_additional_rate, contract_base_rate, total_installments) "
                + "VALUES (?, ?, '2026-01-10', '2027-01-10', 10000000, 1.5, 4.5, 12)", productId, memberId);
        return insert("INSERT INTO loan_account (loan_contract_id, repayment_bank_code, repayment_account_no, "
                + "account_no, loan_status_id, loan_principal_balance, monthly_payment_day, last_confirmed_installment_no) "
                + "VALUES (?, '999', '110-000-000001', ?, 2, 10000000, 10, 0)", contractId, accountNo);
    }

    private long insert(String sql, Object... args) {
        jdbcTemplate.update(sql, args);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
