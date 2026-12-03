package com.repayment.domain.repayment.exception;

import com.repayment.global.code.ErrorCode;
import com.repayment.global.exception.BusinessException;

/**
 * 해결 표시하려는 Job 실패 기록이 없다.
 */
public class AutoDebitRepaymentJobFailureNotFoundException extends BusinessException {

    private final Long jobFailureId;

    public AutoDebitRepaymentJobFailureNotFoundException(Long jobFailureId) {
        super(ErrorCode.AUTO_DEBIT_REPAYMENT_JOB_FAILURE_NOT_FOUND);
        this.jobFailureId = jobFailureId;
    }

    public Long getJobFailureId() {
        return jobFailureId;
    }

    @Override
    public String getMessage() {
        return super.getMessage() + " jobFailureId=" + jobFailureId;
    }
}
