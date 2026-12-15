package com.repayment.batch.listener;

import com.repayment.domain.repayment.dto.response.AutoDebitTargetResponse;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAbortedException;
import com.repayment.domain.repayment.exception.CollectionResultPendingException;
import com.repayment.domain.repayment.mapper.AutoDebitRepaymentJobFailureMapper;
import com.repayment.global.code.AutoDebitRepaymentFailureReason;
import com.repayment.global.exception.DataInconsistencyException;
import com.repayment.global.util.TransientDatabaseErrors;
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
import org.springframework.batch.core.step.skip.SkipLimitExceededException;
import org.springframework.batch.item.Chunk;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 자동 이체 상환 Step이 실패로 끝나면, 담당자가 해결하고 다시 실행하도록 Job 실패를 남긴다.
 * Reader와 Processor가 같은 DB 예외를 던지므로, 실패 이유는 실패한 단계와 그 예외를 함께 보고 정한다.
 * 그 뒤 chunk 처리를 마치면 지난 실패는 지운다.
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

    private AutoDebitRepaymentFailureReason failureReason;

    @Override
    public void onReadError(Exception ex) {
        failureReason = AutoDebitRepaymentFailureReason.TARGET_READ_FAILED;
    }

    // 대출 데이터 불일치는 그 대출만 skip하므로 기억하지 않는다. skip 상한을 넘은 것은 Step이 끝날 때 실패 예외로 안다.
    @Override
    public void onProcessError(Long loanAccountId, Exception e) {
        if (e instanceof DataInconsistencyException) {
            return;
        }
        if (TransientDatabaseErrors.matches(e)) {
            failureReason = AutoDebitRepaymentFailureReason.REPAYABLE_AMOUNT_DB_ERROR;
        } else if (e instanceof IllegalArgumentException) {
            failureReason = AutoDebitRepaymentFailureReason.CODE_DATA_MISMATCH;
        } else {
            failureReason = null;
        }
    }

    // Writer는 Job을 멈춰야 할 때만 중단 예외를 던진다. 원인은 펌뱅킹 응답 없음 아니면 DB 오류다.
    @Override
    public void onWriteError(Exception exception, Chunk<? extends AutoDebitTargetResponse> items) {
        if (!(exception instanceof AutoDebitRepaymentAbortedException aborted)) {
            failureReason = null;
        } else if (aborted.getCause() instanceof CollectionResultPendingException) {
            failureReason = AutoDebitRepaymentFailureReason.FIRMBANKING_NOT_RESPONDING;
        } else {
            failureReason = AutoDebitRepaymentFailureReason.COLLECTION_REQUEST_SAVE_FAILED;
        }
    }

    @Override
    public void afterChunk(ChunkContext context) {
        failureReason = null;
    }

    // 어느 단계에서도 실패 이유를 정하지 못했으면 알 수 없음으로 남긴다.
    // 실패 기록은 JobExecution마다 1행이라, 파티션 여러 개가 실패하면 처음 실패한 파티션만 남는다.
    // 나머지 파티션의 실패 이유는 경고 로그로 남긴다.
    // 그 밖의 이유로 남기지 못해도 Step 결과는 그대로 두고, 담당자가 찾을 수 있게 에러 로그를 남긴다.
    @Override
    public ExitStatus afterStep(StepExecution stepExecution) {
        if (stepExecution.getStatus() != BatchStatus.FAILED) {
            return null;
        }
        Long jobExecutionId = stepExecution.getJobExecutionId();
        AutoDebitRepaymentFailureReason reason = decideReason(stepExecution);
        LocalDate businessDate = stepExecution.getJobParameters().getLocalDate("businessDate");
        try {
            autoDebitRepaymentJobFailureMapper.insertJobFailure(jobExecutionId, businessDate, reason);
        } catch (DuplicateKeyException e) {
            log.warn("자동 이체 상환 Job 실패 기록이 이미 있어 이 Step의 실패 이유는 로그로만 남김 jobExecutionId={} stepName={} failureReason={}",
                    jobExecutionId, stepExecution.getStepName(), reason);
        } catch (RuntimeException e) {
            log.error("자동 이체 상환 Job 실패 기록 저장 실패 jobExecutionId={} businessDate={} failureReason={}",
                    jobExecutionId, businessDate, reason, e);
        }
        return null;
    }

    private AutoDebitRepaymentFailureReason decideReason(StepExecution stepExecution) {
        if (stepExecution.getFailureExceptions().stream().anyMatch(this::isSkipLimitExceeded)) {
            return AutoDebitRepaymentFailureReason.DATA_INCONSISTENCY_LIMIT_EXCEEDED;
        }
        return failureReason == null ? AutoDebitRepaymentFailureReason.UNKNOWN : failureReason;
    }

    // Spring Batch가 다른 예외로 감싸 남길 수 있어 원인을 따라간다.
    private boolean isSkipLimitExceeded(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SkipLimitExceededException) {
                return true;
            }
        }
        return false;
    }
}
