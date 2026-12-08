package com.repayment.domain.repayment.exception;

import com.repayment.global.code.ErrorCode;
import com.repayment.global.exception.BusinessException;

/**
 * 재시작하려는 JobExecution이 없거나 자동 이체 상환 Job의 것이 아니다.
 */
public class AutoDebitRepaymentExecutionNotFoundException extends BusinessException {

    private final Long jobExecutionId;

    public AutoDebitRepaymentExecutionNotFoundException(Long jobExecutionId) {
        super(ErrorCode.AUTO_DEBIT_REPAYMENT_EXECUTION_NOT_FOUND);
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
