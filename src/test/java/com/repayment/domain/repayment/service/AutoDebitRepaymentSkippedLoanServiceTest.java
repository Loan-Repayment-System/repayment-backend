package com.repayment.domain.repayment.service;

import com.repayment.domain.repayment.mapper.AutoDebitRepaymentSkippedLoanMapper;
import com.repayment.global.code.AutoDebitRepaymentSkipReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
@DisplayName("자동 이체 상환 건너뛴 대출 기록")
class AutoDebitRepaymentSkippedLoanServiceTest {

    private static final long JOB_EXECUTION_ID = 7L;
    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 1);

    @Mock
    private AutoDebitRepaymentSkippedLoanMapper autoDebitRepaymentSkippedLoanMapper;

    @Mock
    private PlatformTransactionManager transactionManager;

    private AutoDebitRepaymentSkippedLoanService service;

    @BeforeEach
    void setUp() {
        service = new AutoDebitRepaymentSkippedLoanService(autoDebitRepaymentSkippedLoanMapper,
                new TransactionTemplate(transactionManager));
    }

    @Test
    @DisplayName("(실행 7, 12/1, 대출 1, 집금 거절)을 기록하면 그 값 그대로 저장한다")
    void 넘긴_값_그대로_저장한다() {
        // when
        service.record(JOB_EXECUTION_ID, BUSINESS_DATE, 1L, AutoDebitRepaymentSkipReason.COLLECTION_FAILED);

        // then
        then(autoDebitRepaymentSkippedLoanMapper).should().insertSkippedLoan(JOB_EXECUTION_ID, BUSINESS_DATE, 1L,
                AutoDebitRepaymentSkipReason.COLLECTION_FAILED);
    }

    // Writer가 DB 예외를 던지면 chunk를 다시 써 이중 출금한다
    @Test
    @DisplayName("저장이 커넥션 획득 실패로 실패해도 예외를 던지지 않는다")
    void 저장에_실패해도_예외를_던지지_않는다() {
        // given
        given(autoDebitRepaymentSkippedLoanMapper.insertSkippedLoan(JOB_EXECUTION_ID, BUSINESS_DATE, 1L,
                AutoDebitRepaymentSkipReason.COLLECTION_FAILED))
                .willThrow(new CannotCreateTransactionException("connection"));

        // when
        Throwable thrown = catchThrowable(() -> service.record(JOB_EXECUTION_ID, BUSINESS_DATE, 1L,
                AutoDebitRepaymentSkipReason.COLLECTION_FAILED));

        // then
        assertThat(thrown).isNull();
    }
}
