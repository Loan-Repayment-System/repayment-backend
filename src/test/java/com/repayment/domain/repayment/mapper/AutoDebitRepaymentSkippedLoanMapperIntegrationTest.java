package com.repayment.domain.repayment.mapper;

import com.repayment.TestcontainersConfig;
import com.repayment.global.code.AutoDebitRepaymentSkipReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
@Transactional
@DisplayName("자동 이체 상환 건너뛴 대출 매퍼")
class AutoDebitRepaymentSkippedLoanMapperIntegrationTest {

    private static final long JOB_EXECUTION_ID = 7L;
    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 1);

    @Autowired
    private AutoDebitRepaymentSkippedLoanMapper autoDebitRepaymentSkippedLoanMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long loanAccountId1;
    private long loanAccountId2;

    @BeforeEach
    void setUp() {
        long memberId = insert("INSERT INTO member (login_id, password, name) VALUES ('skipped-loan-test', 'pw', '테스트')");
        long productId = insert("INSERT INTO loan_product (interest_type_id, repayment_method_id, name, additional_rate) "
                + "VALUES (1, 2, '테스트 상품', 1.5)");
        loanAccountId1 = insertLoanAccount(productId, memberId, "900-000-000501");
        loanAccountId2 = insertLoanAccount(productId, memberId, "900-000-000502");
    }

    @Nested
    @DisplayName("건너뛴 대출을 저장할 때")
    class 건너뛴_대출_저장 {

        @Test
        @DisplayName("(실행 7, 12/1, 대출 1, 대출 데이터 불일치)를 넣으면 그 값 그대로 1행이 생기고 건너뛴 이유 id는 1이다")
        void 넘긴_값_그대로_1행을_넣는다() {
            // when
            autoDebitRepaymentSkippedLoanMapper.insertSkippedLoan(JOB_EXECUTION_ID, BUSINESS_DATE, loanAccountId1,
                    AutoDebitRepaymentSkipReason.LOAN_DATA_INCONSISTENCY);

            // then
            List<Map<String, Object>> rows = findRows(JOB_EXECUTION_ID);
            assertThat(rows).hasSize(1);
            Map<String, Object> row = rows.get(0);
            assertThat(row.get("business_date").toString()).isEqualTo("2026-12-01");
            assertThat(((Number) row.get("loan_account_id")).longValue()).isEqualTo(loanAccountId1);
            assertThat(((Number) row.get("auto_debit_repayment_skip_reason_id")).intValue()).isEqualTo(1);
        }

        @Test
        @DisplayName("실행 7에서 대출 1을 이미 저장했으면 대출 2를 집금 거절로 넣을 때 실행 7에 2행이 남는다")
        void 한_실행에서_여러_대출을_넣는다() {
            // given
            autoDebitRepaymentSkippedLoanMapper.insertSkippedLoan(JOB_EXECUTION_ID, BUSINESS_DATE, loanAccountId1,
                    AutoDebitRepaymentSkipReason.LOAN_DATA_INCONSISTENCY);

            // when
            autoDebitRepaymentSkippedLoanMapper.insertSkippedLoan(JOB_EXECUTION_ID, BUSINESS_DATE, loanAccountId2,
                    AutoDebitRepaymentSkipReason.COLLECTION_FAILED);

            // then
            assertThat(findRows(JOB_EXECUTION_ID))
                    .extracting(row -> ((Number) row.get("loan_account_id")).longValue(),
                            row -> ((Number) row.get("auto_debit_repayment_skip_reason_id")).intValue())
                    .containsExactlyInAnyOrder(tuple(loanAccountId1, 1), tuple(loanAccountId2, 2));
        }
    }

    private long insertLoanAccount(long productId, long memberId, String accountNo) {
        long contractId = insert("INSERT INTO loan_contract (loan_product_id, member_id, contract_date, maturity_date, "
                + "contract_principal, contract_additional_rate, contract_base_rate, total_installments) "
                + "VALUES (?, ?, '2026-01-10', '2027-01-10', 10000000, 1.5, 4.5, 12)", productId, memberId);
        return insert("INSERT INTO loan_account (loan_contract_id, repayment_bank_code, repayment_account_no, "
                + "account_no, loan_status_id, loan_principal_balance, monthly_payment_day) "
                + "VALUES (?, '999', '200-000-000001', ?, 1, 10000000, 10)", contractId, accountNo);
    }

    private List<Map<String, Object>> findRows(long batchJobExecutionId) {
        return jdbcTemplate.queryForList("SELECT business_date, loan_account_id, auto_debit_repayment_skip_reason_id "
                + "FROM auto_debit_repayment_skipped_loan WHERE batch_job_execution_id = ?", batchJobExecutionId);
    }

    private long insert(String sql, Object... args) {
        jdbcTemplate.update(sql, args);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
