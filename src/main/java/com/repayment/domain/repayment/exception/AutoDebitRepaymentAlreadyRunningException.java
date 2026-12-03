package com.repayment.domain.repayment.exception;

import com.repayment.global.code.ErrorCode;
import com.repayment.global.exception.BusinessException;

/**
 * 재시작하려는 JobExecution의 JobInstance가 아직 실행 중이다. 원인은 cause로 남는다.
 */
public class AutoDebitRepaymentAlreadyRunningException extends BusinessException {

    private final Long jobExecutionId;

    public AutoDebitRepaymentAlreadyRunningException(Long jobExecutionId, Throwable cause) {
        super(ErrorCode.AUTO_DEBIT_REPAYMENT_ALREADY_RUNNING, cause);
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
