package com.repayment.domain.failure.mapper;

import com.repayment.TestcontainersConfig;
import com.repayment.domain.failure.dto.response.ProcessingFailureResponse;
import com.repayment.global.code.FailureResult;
import com.repayment.global.code.FailureType;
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
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
@Transactional
@DisplayName("처리 실패 매퍼")
class ProcessingFailureMapperIntegrationTest {

    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 1);
    private static final LocalDateTime OCCURRED_AT = LocalDateTime.of(2026, 12, 1, 9, 0, 30);

    @Autowired
    private ProcessingFailureMapper processingFailureMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long loanAccountId;
    private long repaymentScheduleId;
    private long collectionRequestId;

    @BeforeEach
    void setUp() {
        long memberId = insert("INSERT INTO member (login_id, password, name) VALUES ('failure-test', 'pw', '테스트')");
        long productId = insert("INSERT INTO loan_product (interest_type_id, repayment_method_id, name, additional_rate) "
                + "VALUES (1, 2, '테스트 상품', 1.5)");
        long contractId = insert("INSERT INTO loan_contract (loan_product_id, member_id, contract_date, maturity_date, "
                + "contract_principal, contract_additional_rate, contract_base_rate, total_installments) "
                + "VALUES (?, ?, '2026-01-10', '2027-01-10', 10000000, 1.5, 4.5, 12)", productId, memberId);
        loanAccountId = insert("INSERT INTO loan_account (loan_contract_id, repayment_bank_code, repayment_account_no, "
                + "account_no, loan_status_id, loan_principal_balance, monthly_payment_day) "
                + "VALUES (?, '999', '200-000-000001', '900-000-000501', 1, 10000000, 10)", contractId);
        repaymentScheduleId = insert("INSERT INTO repayment_schedule (loan_account_id, installment_no, "
                + "repayment_schedule_status_id, scheduled_date) VALUES (?, 11, 2, '2026-12-10')", loanAccountId);
        collectionRequestId = insert("INSERT INTO collection_request (loan_account_id, repayment_channel_id, "
                + "collection_request_status_id, send_date, telegram_no, sent_at, withdrawal_bank_code, "
                + "withdrawal_account_no, amount, next_retry_at) "
                + "VALUES (?, 2, 2, '2026-12-01', 1, '2026-12-01 09:00:10', '999', '200-000-000001', 30000, "
                + "'2026-12-01 09:01:10')", loanAccountId);
    }

    @Nested
    @DisplayName("처리 실패를 저장할 때")
    class 처리_실패_저장 {

        @Test
        @DisplayName("(상환 반영 실패, 재처리 중단, 12/1, 대출·회차·집금 요청, 사유, 예외 클래스, 배치 실행 7, 09:00:30)을 넣으면 그 값 그대로 1행이 생기고 해결 일시·해결 메모는 NULL이다")
        void 넘긴_값_그대로_1행을_넣는다() {
            // given
            ProcessingFailureResponse failure = ProcessingFailureResponse.builder()
                    .failureTypeId(FailureType.REPAYMENT_REFLECTION_FAILED)
                    .failureResultId(FailureResult.RETRY_STOPPED)
                    .businessDate(BUSINESS_DATE)
                    .loanAccountId(loanAccountId)
                    .repaymentScheduleId(repaymentScheduleId)
                    .collectionRequestId(collectionRequestId)
                    .reason("충당하고 금액이 남음")
                    .exceptionClass("com.repayment.domain.repayment.exception.RepaymentAmountLeftOverException")
                    .batchJobExecutionId(7L)
                    .occurredAt(OCCURRED_AT)
                    .build();

            // when
            processingFailureMapper.insertProcessingFailure(failure);

            // then
            Map<String, Object> row = findRow(failure.getProcessingFailureId());
            assertThat(((Number) row.get("failure_type_id")).intValue()).isEqualTo(12);
            assertThat(((Number) row.get("failure_result_id")).intValue()).isEqualTo(3);
            assertThat(row.get("business_date").toString()).isEqualTo("2026-12-01");
            assertThat(((Number) row.get("loan_account_id")).longValue()).isEqualTo(loanAccountId);
            assertThat(((Number) row.get("repayment_schedule_id")).longValue()).isEqualTo(repaymentScheduleId);
            assertThat(((Number) row.get("collection_request_id")).longValue()).isEqualTo(collectionRequestId);
            assertThat(row.get("reason")).isEqualTo("충당하고 금액이 남음");
            assertThat(row.get("exception_class"))
                    .isEqualTo("com.repayment.domain.repayment.exception.RepaymentAmountLeftOverException");
            assertThat(((Number) row.get("batch_job_execution_id")).longValue()).isEqualTo(7L);
            assertThat(row.get("occurred_at")).isEqualTo(OCCURRED_AT);
            assertThat(row.get("resolved_at")).isNull();
            assertThat(row.get("resolution_note")).isNull();
        }

        @Test
        @DisplayName("대상 없이 (Job 실행 실패, Job 실패, 12/1, 사유, 09:00:30)만 넣으면 1행이 생기고 대출·회차·집금 요청·배치 실행 ID는 NULL이다")
        void 대상_없이도_넣는다() {
            // given
            ProcessingFailureResponse failure = ProcessingFailureResponse.builder()
                    .failureTypeId(FailureType.AUTO_DEBIT_JOB_LAUNCH_FAILED)
                    .failureResultId(FailureResult.JOB_FAILED)
                    .businessDate(BUSINESS_DATE)
                    .reason("메타 테이블에 접근하지 못함")
                    .occurredAt(OCCURRED_AT)
                    .build();

            // when
            processingFailureMapper.insertProcessingFailure(failure);

            // then
            Map<String, Object> row = findRow(failure.getProcessingFailureId());
            assertThat(((Number) row.get("failure_type_id")).intValue()).isEqualTo(6);
            assertThat(((Number) row.get("failure_result_id")).intValue()).isEqualTo(1);
            assertThat(row.get("loan_account_id")).isNull();
            assertThat(row.get("repayment_schedule_id")).isNull();
            assertThat(row.get("collection_request_id")).isNull();
            assertThat(row.get("batch_job_execution_id")).isNull();
        }

        @Test
        @DisplayName("처리 실패를 넣으면 DB가 만든 id가 DTO에 채워진다")
        void 만든_id를_채운다() {
            // given
            ProcessingFailureResponse failure = ProcessingFailureResponse.builder()
                    .failureTypeId(FailureType.COLLECTION_REJECTED)
                    .failureResultId(FailureResult.ITEM_SKIPPED)
                    .businessDate(BUSINESS_DATE)
                    .loanAccountId(loanAccountId)
                    .reason("업체번호 오류")
                    .occurredAt(OCCURRED_AT)
                    .build();

            // when
            processingFailureMapper.insertProcessingFailure(failure);

            // then
            Long lastId = jdbcTemplate.queryForObject("SELECT MAX(processing_failure_id) FROM processing_failure", Long.class);
            assertThat(failure.getProcessingFailureId()).isEqualTo(lastId);
        }
    }

    private Map<String, Object> findRow(Long processingFailureId) {
        return jdbcTemplate.queryForMap("SELECT failure_type_id, failure_result_id, business_date, loan_account_id, "
                + "repayment_schedule_id, collection_request_id, reason, exception_class, batch_job_execution_id, "
                + "occurred_at, resolved_at, resolution_note FROM processing_failure WHERE processing_failure_id = ?",
                processingFailureId);
    }

    private long insert(String sql, Object... args) {
        jdbcTemplate.update(sql, args);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
