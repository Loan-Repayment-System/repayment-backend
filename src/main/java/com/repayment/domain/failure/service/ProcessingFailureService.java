package com.repayment.domain.failure.service;

import com.repayment.domain.failure.dto.response.ProcessingFailureResponse;
import com.repayment.domain.failure.mapper.ProcessingFailureMapper;
import com.repayment.global.code.FailureResult;
import com.repayment.global.code.FailureType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 담당자가 확인해야 할 실패를 처리 실패 기록에 남긴다. 기준일과 발생 일시는 기록하는 시각으로 채운다.
 * 기록에 실패해도 실패를 남긴 쪽의 처리는 이어가야 하므로 예외를 던지지 않고, 원래 실패와 함께 에러 로그를 남긴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProcessingFailureService {

    private static final int MAX_REASON_LENGTH = 1000;

    private final ProcessingFailureMapper processingFailureMapper;
    private final Clock clock;

    public void recordJobFailed(FailureType failureType, Long loanAccountId, Long batchJobExecutionId,
                                Throwable cause) {
        record(failureType, FailureResult.JOB_FAILED, loanAccountId, null, batchJobExecutionId, cause);
    }

    public void recordLoanSkipped(FailureType failureType, Long loanAccountId, Throwable cause) {
        record(failureType, FailureResult.ITEM_SKIPPED, loanAccountId, null, null, cause);
    }

    public void recordCollectionRequestFailed(FailureType failureType, FailureResult failureResult,
                                              Long loanAccountId, Long collectionRequestId, Throwable cause) {
        record(failureType, failureResult, loanAccountId, collectionRequestId, null, cause);
    }

    private void record(FailureType failureType, FailureResult failureResult, Long loanAccountId,
                        Long collectionRequestId, Long batchJobExecutionId, Throwable cause) {
        // DATETIME은 초 미만을 반올림해 저장하므로 먼저 버린다.
        LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
        ProcessingFailureResponse failure = ProcessingFailureResponse.builder()
                .failureTypeId(failureType)
                .failureResultId(failureResult)
                .businessDate(now.toLocalDate())
                .loanAccountId(loanAccountId)
                .collectionRequestId(collectionRequestId)
                .reason(reason(failureType, cause))
                .exceptionClass(cause == null ? null : cause.getClass().getName())
                .batchJobExecutionId(batchJobExecutionId)
                .occurredAt(now)
                .build();
        try {
            processingFailureMapper.insertProcessingFailure(failure);
        } catch (RuntimeException e) {
            log.error("처리 실패 기록 저장 실패 failureType={} failureResult={} loanAccountId={} collectionRequestId={} "
                            + "batchJobExecutionId={} cause={}", failureType, failureResult, loanAccountId,
                    collectionRequestId, batchJobExecutionId, cause, e);
        }
    }

    // 예외 메시지가 없으면 실패 지점 이름으로 대신한다.
    private static String reason(FailureType failureType, Throwable cause) {
        String message = cause == null || cause.getMessage() == null ? failureType.getDescription() : cause.getMessage();
        return message.length() <= MAX_REASON_LENGTH ? message : message.substring(0, MAX_REASON_LENGTH);
    }
}
