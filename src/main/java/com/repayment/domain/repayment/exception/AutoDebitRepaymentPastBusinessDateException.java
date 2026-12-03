package com.repayment.domain.repayment.exception;

import com.repayment.global.code.ErrorCode;
import com.repayment.global.exception.BusinessException;

import java.time.LocalDate;

/**
 * 재시작하려는 JobExecution의 기준일이 오늘이 아니다.
 */
public class AutoDebitRepaymentPastBusinessDateException extends BusinessException {

    private final Long jobExecutionId;
    private final LocalDate businessDate;

    public AutoDebitRepaymentPastBusinessDateException(Long jobExecutionId, LocalDate businessDate) {
        super(ErrorCode.AUTO_DEBIT_REPAYMENT_PAST_BUSINESS_DATE);
        this.jobExecutionId = jobExecutionId;
        this.businessDate = businessDate;
    }

    public Long getJobExecutionId() {
        return jobExecutionId;
    }

    public LocalDate getBusinessDate() {
        return businessDate;
    }

    @Override
    public String getMessage() {
        return super.getMessage() + " jobExecutionId=" + jobExecutionId + " businessDate=" + businessDate;
    }
}
