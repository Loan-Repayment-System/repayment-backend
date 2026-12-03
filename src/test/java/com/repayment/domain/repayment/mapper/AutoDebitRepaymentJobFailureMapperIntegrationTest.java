package com.repayment.domain.repayment.mapper;

import com.repayment.TestcontainersConfig;
import com.repayment.global.code.AutoDebitRepaymentFailurePoint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
@Transactional
@DisplayName("자동 이체 상환 Job 실패 매퍼")
class AutoDebitRepaymentJobFailureMapperIntegrationTest {

    private static final long JOB_EXECUTION_ID = 7L;
    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 1);
    private static final LocalDateTime RESOLVED_AT = LocalDateTime.of(2026, 12, 1, 10, 30, 0);
    private static final LocalDateTime EARLIER_RESOLVED_AT = LocalDateTime.of(2026, 12, 1, 9, 50, 0);

    @Autowired
    private AutoDebitRepaymentJobFailureMapper autoDebitRepaymentJobFailureMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long loanAccountId;

    @BeforeEach
    void setUp() {
        long memberId = insert("INSERT INTO member (login_id, password, name) VALUES ('job-failure-test', 'pw', '테스트')");
        long productId = insert("INSERT INTO loan_product (interest_type_id, repayment_method_id, name, additional_rate) "
                + "VALUES (1, 2, '테스트 상품', 1.5)");
        long contractId = insert("INSERT INTO loan_contract (loan_product_id, member_id, contract_date, maturity_date, "
                + "contract_principal, contract_additional_rate, contract_base_rate, total_installments) "
                + "VALUES (?, ?, '2026-01-10', '2027-01-10', 10000000, 1.5, 4.5, 12)", productId, memberId);
        loanAccountId = insert("INSERT INTO loan_account (loan_contract_id, repayment_bank_code, repayment_account_no, "
                + "account_no, loan_status_id, loan_principal_balance, monthly_payment_day) "
                + "VALUES (?, '999', '200-000-000001', '900-000-000501', 1, 10000000, 10)", contractId);
    }

    @Nested
    @DisplayName("Job 실패를 저장할 때")
    class Job_실패_저장 {

        @Test
        @DisplayName("(실행 7, 12/1, 갚을 금액 계산, 대출)을 넣으면 그 값 그대로 1행이 생기고 실패 지점 id는 2, 해결 일시·해결 메모는 NULL이다")
        void 넘긴_값_그대로_1행을_넣는다() {
            // when
            autoDebitRepaymentJobFailureMapper.insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.REPAYABLE_AMOUNT_CALCULATION, loanAccountId);

            // then
            Map<String, Object> row = findRow(JOB_EXECUTION_ID);
            assertThat(row.get("business_date").toString()).isEqualTo("2026-12-01");
            assertThat(((Number) row.get("auto_debit_repayment_failure_point_id")).intValue()).isEqualTo(2);
            assertThat(((Number) row.get("loan_account_id")).longValue()).isEqualTo(loanAccountId);
            assertThat(row.get("resolved_at")).isNull();
            assertThat(row.get("resolution_note")).isNull();
        }

        @Test
        @DisplayName("대출 없이 (실행 7, 12/1, 대상 조회)를 넣으면 1행이 생기고 대출은 NULL이다")
        void 대출_없이도_넣는다() {
            // when
            autoDebitRepaymentJobFailureMapper.insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.TARGET_READ, null);

            // then
            Map<String, Object> row = findRow(JOB_EXECUTION_ID);
            assertThat(((Number) row.get("auto_debit_repayment_failure_point_id")).intValue()).isEqualTo(1);
            assertThat(row.get("loan_account_id")).isNull();
        }

        @Test
        @DisplayName("실행 7을 이미 저장했으면 실행 7을 다시 넣을 때 유니크 키에 걸려 DuplicateKeyException이 난다")
        void 같은_실행을_다시_넣으면_예외가_난다() {
            // given
            autoDebitRepaymentJobFailureMapper.insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.TARGET_READ, null);

            // when
            Throwable thrown = catchThrowable(() -> autoDebitRepaymentJobFailureMapper.insertJobFailure(
                    JOB_EXECUTION_ID, BUSINESS_DATE, AutoDebitRepaymentFailurePoint.UNKNOWN, null));

            // then
            assertThat(thrown).isInstanceOf(DuplicateKeyException.class);
        }
    }

    @Nested
    @DisplayName("Job 실패 기록 ID로 있는지 확인할 때")
    class Job_실패_기록_ID로_확인 {

        @Test
        @DisplayName("1행을 저장했으면 그 ID로 확인할 때 true다")
        void 있으면_true다() {
            // given
            autoDebitRepaymentJobFailureMapper.insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.TARGET_READ, null);
            long jobFailureId = findJobFailureId(JOB_EXECUTION_ID);

            // when
            boolean exists = autoDebitRepaymentJobFailureMapper.existsById(jobFailureId);

            // then
            assertThat(exists).isTrue();
        }

        @Test
        @DisplayName("행이 없으면 ID 999999로 확인할 때 false다")
        void 없으면_false다() {
            // when
            boolean exists = autoDebitRepaymentJobFailureMapper.existsById(999_999L);

            // then
            assertThat(exists).isFalse();
        }
    }

    @Nested
    @DisplayName("JobExecution ID 목록으로 해결 표시할 때")
    class JobExecution_ID_목록으로_해결_표시 {

        @Test
        @DisplayName("실행 7, 8, 10이 미해결이면 [7, 8]로 해결 표시할 때 7·8만 해결 일시·메모가 채워지고 2를 돌려준다")
        void 목록에_있는_실행만_해결_표시한다() {
            // given
            autoDebitRepaymentJobFailureMapper.insertJobFailure(7L, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.TARGET_READ, null);
            autoDebitRepaymentJobFailureMapper.insertJobFailure(8L, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.TARGET_READ, null);
            autoDebitRepaymentJobFailureMapper.insertJobFailure(10L, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.TARGET_READ, null);

            // when
            int updated = autoDebitRepaymentJobFailureMapper.updateResolvedByBatchJobExecutionIds(
                    List.of(7L, 8L), RESOLVED_AT, "재시작 완료 jobExecutionId=9");

            // then
            assertThat(updated).isEqualTo(2);
            assertThat(List.of(findRow(7L), findRow(8L))).allSatisfy(row -> {
                assertThat(row.get("resolved_at")).isEqualTo(RESOLVED_AT);
                assertThat(row.get("resolution_note")).isEqualTo("재시작 완료 jobExecutionId=9");
            });
            assertThat(findRow(10L).get("resolved_at")).isNull();
            assertThat(findRow(10L).get("resolution_note")).isNull();
        }

        @Test
        @DisplayName("실행 7이 이미 해결됐으면 [7]로 해결 표시해도 기존 해결 일시·메모가 그대로이고 0을 돌려준다")
        void 이미_해결한_행은_덮어쓰지_않는다() {
            // given
            autoDebitRepaymentJobFailureMapper.insertJobFailure(7L, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.TARGET_READ, null);
            autoDebitRepaymentJobFailureMapper.updateResolvedByBatchJobExecutionIds(
                    List.of(7L), EARLIER_RESOLVED_AT, "담당자 확인");

            // when
            int updated = autoDebitRepaymentJobFailureMapper.updateResolvedByBatchJobExecutionIds(
                    List.of(7L), RESOLVED_AT, "재시작 완료 jobExecutionId=9");

            // then
            assertThat(updated).isZero();
            Map<String, Object> row = findRow(7L);
            assertThat(row.get("resolved_at")).isEqualTo(EARLIER_RESOLVED_AT);
            assertThat(row.get("resolution_note")).isEqualTo("담당자 확인");
        }
    }

    @Nested
    @DisplayName("Job 실패 기록 ID로 해결 표시할 때")
    class Job_실패_기록_ID로_해결_표시 {

        @Test
        @DisplayName("미해결 행이면 그 ID로 해결 표시할 때 해결 일시·메모가 채워지고 1을 돌려준다")
        void 미해결_행을_해결_표시한다() {
            // given
            autoDebitRepaymentJobFailureMapper.insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.TARGET_READ, null);
            long jobFailureId = findJobFailureId(JOB_EXECUTION_ID);

            // when
            int updated = autoDebitRepaymentJobFailureMapper.updateResolvedById(
                    jobFailureId, RESOLVED_AT, "13:00 정시 실행이 처리");

            // then
            assertThat(updated).isEqualTo(1);
            Map<String, Object> row = findRow(JOB_EXECUTION_ID);
            assertThat(row.get("resolved_at")).isEqualTo(RESOLVED_AT);
            assertThat(row.get("resolution_note")).isEqualTo("13:00 정시 실행이 처리");
        }

        @Test
        @DisplayName("이미 해결된 행이면 그 ID로 해결 표시해도 기존 해결 일시·메모가 그대로이고 0을 돌려준다")
        void 이미_해결한_행은_덮어쓰지_않는다() {
            // given
            autoDebitRepaymentJobFailureMapper.insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.TARGET_READ, null);
            long jobFailureId = findJobFailureId(JOB_EXECUTION_ID);
            autoDebitRepaymentJobFailureMapper.updateResolvedById(jobFailureId, EARLIER_RESOLVED_AT, "담당자 확인");

            // when
            int updated = autoDebitRepaymentJobFailureMapper.updateResolvedById(
                    jobFailureId, RESOLVED_AT, "13:00 정시 실행이 처리");

            // then
            assertThat(updated).isZero();
            Map<String, Object> row = findRow(JOB_EXECUTION_ID);
            assertThat(row.get("resolved_at")).isEqualTo(EARLIER_RESOLVED_AT);
            assertThat(row.get("resolution_note")).isEqualTo("담당자 확인");
        }
    }

    private long findJobFailureId(long batchJobExecutionId) {
        return jdbcTemplate.queryForObject("SELECT auto_debit_repayment_job_failure_id "
                + "FROM auto_debit_repayment_job_failure WHERE batch_job_execution_id = ?", Long.class, batchJobExecutionId);
    }

    private Map<String, Object> findRow(long batchJobExecutionId) {
        return jdbcTemplate.queryForMap("SELECT business_date, auto_debit_repayment_failure_point_id, loan_account_id, "
                + "resolved_at, resolution_note FROM auto_debit_repayment_job_failure WHERE batch_job_execution_id = ?",
                batchJobExecutionId);
    }

    private long insert(String sql, Object... args) {
        jdbcTemplate.update(sql, args);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
