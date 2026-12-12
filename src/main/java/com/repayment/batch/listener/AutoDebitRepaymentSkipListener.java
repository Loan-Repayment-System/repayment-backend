package com.repayment.batch.listener;

import com.repayment.domain.repayment.dto.response.AutoDebitTargetResponse;
import com.repayment.domain.repayment.service.AutoDebitRepaymentSkippedLoanService;
import com.repayment.global.code.AutoDebitRepaymentSkipReason;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.SkipListener;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 자동 이체 상환에서 skip한 대출을 로그와 건너뛴 대출 기록으로 남긴다. skip이 있어도 Job은 완료되므로, 이 기록으로만 드러난다.
 * skip 대상은 대출 데이터 불일치뿐이다.
 */
@Slf4j
@Component
@StepScope
public class AutoDebitRepaymentSkipListener implements SkipListener<Long, AutoDebitTargetResponse> {

    private final AutoDebitRepaymentSkippedLoanService autoDebitRepaymentSkippedLoanService;
    private final Long jobExecutionId;
    private final LocalDate businessDate;

    public AutoDebitRepaymentSkipListener(AutoDebitRepaymentSkippedLoanService autoDebitRepaymentSkippedLoanService,
                                          @Value("#{stepExecution.jobExecutionId}") Long jobExecutionId,
                                          @Value("#{jobParameters['businessDate']}") LocalDate businessDate) {
        this.autoDebitRepaymentSkippedLoanService = autoDebitRepaymentSkippedLoanService;
        this.jobExecutionId = jobExecutionId;
        this.businessDate = businessDate;
    }

    @Override
    public void onSkipInProcess(Long loanAccountId, Throwable t) {
        log.warn("자동 이체 상환 대상에서 skip loanAccountId={}", loanAccountId, t);
        autoDebitRepaymentSkippedLoanService.record(jobExecutionId, businessDate, loanAccountId,
                AutoDebitRepaymentSkipReason.LOAN_DATA_INCONSISTENCY);
    }
}
