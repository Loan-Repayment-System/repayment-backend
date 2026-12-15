package com.repayment.domain.repayment.service;

import com.repayment.domain.repayment.mapper.AutoDebitRepaymentSkippedLoanMapper;
import com.repayment.global.code.AutoDebitRepaymentSkipReason;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;

/**
 * 자동 이체 상환에서 건너뛴 대출을 담당자가 확인하도록 남긴다.
 * Writer가 DB 예외를 던지면 chunk를 다시 써 이중 출금하고, skip 리스너가 던지면 Step이 실패하므로,
 * 남기지 못해도 예외를 던지지 않고 담당자가 찾을 수 있게 에러 로그를 남긴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AutoDebitRepaymentSkippedLoanService {

    private final AutoDebitRepaymentSkippedLoanMapper autoDebitRepaymentSkippedLoanMapper;
    private final TransactionTemplate transactionTemplate;

    // chunk 안에서 트랜잭션 없이 매퍼를 부르면 커넥션이 chunk 끝까지 묶여 트랜잭션 안에서 저장한다.
    // @Transactional은 커넥션 획득·커밋 실패를 이 메서드 밖으로 던지므로, 예외를 잡을 수 있게 안에서 연다.
    public void record(Long jobExecutionId, LocalDate businessDate, Long loanAccountId,
                       AutoDebitRepaymentSkipReason skipReason) {
        try {
            transactionTemplate.executeWithoutResult(status -> autoDebitRepaymentSkippedLoanMapper
                    .insertSkippedLoan(jobExecutionId, businessDate, loanAccountId, skipReason));
        } catch (RuntimeException e) {
            log.error("자동 이체 상환 건너뛴 대출 저장 실패 jobExecutionId={} businessDate={} loanAccountId={} skipReason={}",
                    jobExecutionId, businessDate, loanAccountId, skipReason, e);
        }
    }
}
