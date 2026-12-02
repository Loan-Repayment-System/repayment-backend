package com.repayment.domain.repayment.mapper;

import com.repayment.global.code.AutoDebitRepaymentFailurePoint;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;

@Mapper
public interface AutoDebitRepaymentJobFailureMapper {

    int insertJobFailure(@Param("batchJobExecutionId") Long batchJobExecutionId,
                         @Param("businessDate") LocalDate businessDate,
                         @Param("failurePoint") AutoDebitRepaymentFailurePoint failurePoint,
                         @Param("loanAccountId") Long loanAccountId);
}
