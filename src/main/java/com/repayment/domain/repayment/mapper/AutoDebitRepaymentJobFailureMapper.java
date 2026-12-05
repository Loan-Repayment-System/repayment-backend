package com.repayment.domain.repayment.mapper;

import com.repayment.global.code.AutoDebitRepaymentFailurePoint;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface AutoDebitRepaymentJobFailureMapper {

    int insertJobFailure(@Param("batchJobExecutionId") Long batchJobExecutionId,
                         @Param("businessDate") LocalDate businessDate,
                         @Param("failurePoint") AutoDebitRepaymentFailurePoint failurePoint,
                         @Param("loanAccountId") Long loanAccountId);

    boolean existsById(Long autoDebitRepaymentJobFailureId);

    // 빈 목록은 받지 않는다. IN ()이 되어 SQL이 깨진다.
    int updateResolvedByBatchJobExecutionIds(@Param("batchJobExecutionIds") List<Long> batchJobExecutionIds,
                                             @Param("resolvedAt") LocalDateTime resolvedAt,
                                             @Param("resolutionNote") String resolutionNote);

    int updateResolvedById(@Param("autoDebitRepaymentJobFailureId") Long autoDebitRepaymentJobFailureId,
                           @Param("resolvedAt") LocalDateTime resolvedAt,
                           @Param("resolutionNote") String resolutionNote);
}
