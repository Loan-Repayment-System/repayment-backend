package com.repayment.domain.failure.dto.response;

import com.repayment.global.code.FailureResult;
import com.repayment.global.code.FailureType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 처리 실패 1건. processingFailureId는 INSERT할 때 DB가 만든 값으로 채워진다.
 * 무엇이 실패했는지에 따라 loanAccountId, repaymentScheduleId, collectionRequestId, batchJobExecutionId 중 필요한 것만 채운다.
 */
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProcessingFailureResponse {

    private Long processingFailureId;
    private FailureType failureTypeId;
    private FailureResult failureResultId;
    private LocalDate businessDate;
    private Long loanAccountId;
    private Long repaymentScheduleId;
    private Long collectionRequestId;
    private String reason;
    private String exceptionClass;
    private Long batchJobExecutionId;
    private LocalDateTime occurredAt;
    private LocalDateTime resolvedAt;
    private String resolutionNote;
}
