package com.repayment.batch.listener;

import com.repayment.domain.repayment.dto.response.AutoDebitTargetResponse;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAbortedException;
import com.repayment.domain.repayment.exception.CollectionResultPendingException;
import com.repayment.domain.repayment.mapper.AutoDebitRepaymentJobFailureMapper;
import com.repayment.global.code.AutoDebitRepaymentFailurePoint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ChunkListener;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.ItemProcessListener;
import org.springframework.batch.core.ItemReadListener;
import org.springframework.batch.core.ItemWriteListener;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.StepExecutionListener;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.item.Chunk;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 자동 이체 상환 Step이 실패로 끝나면, 담당자가 해결하고 다시 실행하도록 Job 실패를 남긴다.
 * 실패 지점과 처리하던 대출은 마지막으로 실패한 단계에서 정한다. 그 뒤 chunk가 커밋되면 지난 실패는 지운다.
 * 실패를 Step 실행마다 따로 기억해야 하므로 Step 범위로 둔다.
 */
@Slf4j
@Component
@StepScope
@RequiredArgsConstructor
public class AutoDebitRepaymentJobFailureListener implements StepExecutionListener, ChunkListener,
        ItemReadListener<Long>, ItemProcessListener<Long, AutoDebitTargetResponse>,
        ItemWriteListener<AutoDebitTargetResponse> {

    private final AutoDebitRepaymentJobFailureMapper autoDebitRepaymentJobFailureMapper;

    private AutoDebitRepaymentFailurePoint failurePoint;
    private Long failedLoanAccountId;

    @Override
    public void onReadError(Exception ex) {
        remember(AutoDebitRepaymentFailurePoint.TARGET_READ, null);
    }

    @Override
    public void onProcessError(Long loanAccountId, Exception e) {
        remember(AutoDebitRepaymentFailurePoint.REPAYABLE_AMOUNT_CALCULATION, loanAccountId);
    }

    // Writer는 Job을 멈춰야 할 때만 중단 예외를 던진다. 원인이 응답 없음이면 집금 결과 미확정, 아니면 상환 요청이다.
    // 중단 예외가 아니면 Writer가 잡지 못한 Error이므로 대출을 알 수 없다.
    @Override
    public void onWriteError(Exception exception, Chunk<? extends AutoDebitTargetResponse> items) {
        if (!(exception instanceof AutoDebitRepaymentAbortedException aborted)) {
            remember(AutoDebitRepaymentFailurePoint.REPAYMENT_REQUEST, null);
            return;
        }
        if (aborted.getCause() instanceof CollectionResultPendingException) {
            remember(AutoDebitRepaymentFailurePoint.COLLECTION_RESULT_PENDING, aborted.getLoanAccountId());
        } else {
            remember(AutoDebitRepaymentFailurePoint.REPAYMENT_REQUEST, aborted.getLoanAccountId());
        }
    }

    @Override
    public void afterChunk(ChunkContext context) {
        remember(null, null);
    }

    // 어느 단계에서도 실패를 받지 못했으면 알 수 없음으로 남긴다.
    // 남기지 못해도 Step 결과는 그대로 두고, 담당자가 찾을 수 있게 에러 로그를 남긴다.
    @Override
    public ExitStatus afterStep(StepExecution stepExecution) {
        if (stepExecution.getStatus() != BatchStatus.FAILED) {
            return null;
        }
        Long jobExecutionId = stepExecution.getJobExecutionId();
        AutoDebitRepaymentFailurePoint point =
                failurePoint == null ? AutoDebitRepaymentFailurePoint.UNKNOWN : failurePoint;
        LocalDate businessDate = stepExecution.getJobParameters().getLocalDate("businessDate");
        try {
            autoDebitRepaymentJobFailureMapper.insertJobFailure(jobExecutionId, businessDate, point, failedLoanAccountId);
        } catch (RuntimeException e) {
            log.error("자동 이체 상환 Job 실패 기록 저장 실패 jobExecutionId={} businessDate={} failurePoint={} "
                    + "loanAccountId={}", jobExecutionId, businessDate, point, failedLoanAccountId, e);
        }
        return null;
    }

    private void remember(AutoDebitRepaymentFailurePoint point, Long loanAccountId) {
        failurePoint = point;
        failedLoanAccountId = loanAccountId;
    }
}
