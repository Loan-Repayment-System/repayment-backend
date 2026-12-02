package com.repayment.batch.listener;

import com.repayment.domain.failure.service.ProcessingFailureService;
import com.repayment.domain.repayment.dto.response.AutoDebitTargetResponse;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAbortedException;
import com.repayment.domain.repayment.exception.CollectionResultPendingException;
import com.repayment.global.code.FailureType;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.ItemProcessListener;
import org.springframework.batch.core.ItemReadListener;
import org.springframework.batch.core.ItemWriteListener;
import org.springframework.batch.core.SkipListener;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.StepExecutionListener;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.item.Chunk;
import org.springframework.stereotype.Component;

/**
 * 자동 이체 상환 Step의 실패를 처리 실패 기록에 남긴다.
 *
 * <ul>
 *   <li>skip: skip해도 Job은 완료되므로, 그 대출을 그 건만 건너뜀으로 기록한다.</li>
 *   <li>Step 실패: 마지막으로 실패한 단계를 실패 지점으로, 그때 처리하던 대출과 함께 Job 실패를 기록한다.</li>
 * </ul>
 * 마지막으로 실패한 단계는 Step 실행마다 따로 세야 하므로 Step 범위로 둔다.
 * Writer는 Job을 멈춰야 할 때만 예외를 던지고, 그 원인이 응답 없음이면 집금 결과 미확정, 아니면 상환 요청 실패다.
 */
@Component
@StepScope
@RequiredArgsConstructor
public class AutoDebitRepaymentFailureListener implements StepExecutionListener, ItemReadListener<Long>,
        ItemProcessListener<Long, AutoDebitTargetResponse>, ItemWriteListener<AutoDebitTargetResponse>,
        SkipListener<Long, AutoDebitTargetResponse> {

    private final ProcessingFailureService processingFailureService;

    private FailureType lastFailureType;
    private Long lastFailedLoanAccountId;
    private Throwable lastFailure;

    @Override
    public void onReadError(Exception ex) {
        remember(FailureType.AUTO_DEBIT_TARGET_READ_FAILED, null, ex);
    }

    @Override
    public void onProcessError(Long loanAccountId, Exception e) {
        remember(FailureType.REPAYABLE_AMOUNT_CALCULATION_FAILED, loanAccountId, e);
    }

    @Override
    public void onWriteError(Exception exception, Chunk<? extends AutoDebitTargetResponse> items) {
        Throwable cause = exception.getCause() == null ? exception : exception.getCause();
        Long loanAccountId = exception instanceof AutoDebitRepaymentAbortedException aborted
                ? aborted.getLoanAccountId()
                : null;
        remember(cause instanceof CollectionResultPendingException
                ? FailureType.COLLECTION_RESULT_PENDING
                : FailureType.REPAYMENT_REQUEST_FAILED, loanAccountId, cause);
    }

    @Override
    public void onSkipInProcess(Long loanAccountId, Throwable t) {
        processingFailureService.recordLoanSkipped(FailureType.REPAYABLE_AMOUNT_CALCULATION_FAILED, loanAccountId, t);
    }

    // 어느 단계에서도 실패를 받지 못했으면 배치 중단으로 기록한다.
    @Override
    public ExitStatus afterStep(StepExecution stepExecution) {
        if (stepExecution.getStatus() != BatchStatus.FAILED) {
            return null;
        }
        FailureType failureType = lastFailureType == null ? FailureType.BATCH_ABORTED : lastFailureType;
        Throwable cause = lastFailure != null || stepExecution.getFailureExceptions().isEmpty()
                ? lastFailure
                : stepExecution.getFailureExceptions().get(0);
        processingFailureService.recordJobFailed(failureType, lastFailedLoanAccountId, stepExecution.getJobExecutionId(),
                cause);
        return null;
    }

    private void remember(FailureType failureType, Long loanAccountId, Throwable failure) {
        lastFailureType = failureType;
        lastFailedLoanAccountId = loanAccountId;
        lastFailure = failure;
    }
}
