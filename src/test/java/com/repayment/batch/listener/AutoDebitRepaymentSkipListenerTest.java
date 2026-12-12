package com.repayment.batch.listener;

import com.repayment.domain.acceleration.exception.LoanAccelerationNotFoundException;
import com.repayment.domain.repayment.service.AutoDebitRepaymentSkippedLoanService;
import com.repayment.global.code.AutoDebitRepaymentSkipReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;

import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
@DisplayName("자동 이체 상환 skip 리스너")
class AutoDebitRepaymentSkipListenerTest {

    private static final long JOB_EXECUTION_ID = 7L;
    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 1);

    @Mock
    private AutoDebitRepaymentSkippedLoanService autoDebitRepaymentSkippedLoanService;

    private AutoDebitRepaymentSkipListener listener;

    @BeforeEach
    void setUp() {
        listener = new AutoDebitRepaymentSkipListener(autoDebitRepaymentSkippedLoanService, JOB_EXECUTION_ID,
                BUSINESS_DATE);
    }

    @Test
    @DisplayName("실행 7, 12/1에 대출 3이 기한이익상실 기록 없음으로 skip되면 (실행 7, 12/1, 대출 3, 대출 데이터 불일치)로 남긴다")
    void 계산_중_skip한_대출을_남긴다() {
        // when
        listener.onSkipInProcess(3L, new LoanAccelerationNotFoundException(3L));

        // then
        then(autoDebitRepaymentSkippedLoanService).should().record(JOB_EXECUTION_ID, BUSINESS_DATE, 3L,
                AutoDebitRepaymentSkipReason.LOAN_DATA_INCONSISTENCY);
    }
}
