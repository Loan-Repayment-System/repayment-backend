package com.repayment.domain.repayment.mapper;

import com.repayment.global.code.AutoDebitRepaymentSkipReason;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;

@Mapper
public interface AutoDebitRepaymentSkippedLoanMapper {

    int insertSkippedLoan(@Param("batchJobExecutionId") Long batchJobExecutionId,
                          @Param("businessDate") LocalDate businessDate,
                          @Param("loanAccountId") Long loanAccountId,
                          @Param("skipReason") AutoDebitRepaymentSkipReason skipReason);
}
