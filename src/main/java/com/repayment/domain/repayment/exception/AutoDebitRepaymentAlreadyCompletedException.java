package com.repayment.domain.repayment.exception;

import com.repayment.global.code.ErrorCode;
import com.repayment.global.exception.BusinessException;

/**
 * 재시작하려는 JobExecution의 JobInstance가 이미 완료됐다. 원인은 cause로 남는다.
 */
public class AutoDebitRepaymentAlreadyCompletedException extends BusinessException {

    private final Long jobExecutionId;

    public AutoDebitRepaymentAlreadyCompletedException(Long jobExecutionId, Throwable cause) {
        super(ErrorCode.AUTO_DEBIT_REPAYMENT_ALREADY_COMPLETED, cause);
        this.jobExecutionId = jobExecutionId;
    }

    public Long getJobExecutionId() {
        return jobExecutionId;
    }

    @Override
    public String getMessage() {
        return super.getMessage() + " jobExecutionId=" + jobExecutionId;
    }
}
