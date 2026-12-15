package com.repayment.domain.repayment.service;

import com.repayment.domain.loan.dto.response.LoanAccountStatusResponse;
import com.repayment.domain.loan.exception.LoanAccountNotFoundException;
import com.repayment.domain.loan.exception.LoanStatusJudgmentNotFoundException;
import com.repayment.domain.loan.mapper.LoanAccountMapper;
import com.repayment.domain.loan.mapper.LoanStatusJudgmentMapper;
import com.repayment.domain.repayment.dto.response.RepaymentResultResponse;
import com.repayment.global.code.LoanJudgmentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 상환을 모두 반영한 뒤의 원금잔액·대출 상태·남은 갚을 금액을 읽는다.
 * 세 조회를 한 트랜잭션으로 묶어, 자동 이체 상환 chunk 안에서 불러도 끝나면 커넥션을 바로 돌려준다.
 */
@Service
@RequiredArgsConstructor
public class RepaymentResultService {

    private final LoanAccountMapper loanAccountMapper;
    private final LoanStatusJudgmentMapper loanStatusJudgmentMapper;
    private final RepayableAmountService repayableAmountService;

    @Transactional(readOnly = true)
    public RepaymentResultResponse read(Long loanAccountId, BigDecimal paidAmount, LocalDateTime paidAt,
                                        LocalDate businessDate) {
        LoanAccountStatusResponse loanAccount = loanAccountMapper.findLoanAccountStatus(loanAccountId)
                .orElseThrow(() -> new LoanAccountNotFoundException(loanAccountId));
        // 상태 판정이 방금 판정을 남겼으므로 비어 있으면 데이터 오류다.
        LoanJudgmentStatus latestJudgment = loanStatusJudgmentMapper.findLatestJudgmentStatus(loanAccountId)
                .orElseThrow(() -> new LoanStatusJudgmentNotFoundException(loanAccountId, businessDate));
        BigDecimal remainingRepayableAmount =
                repayableAmountService.calculate(loanAccountId, latestJudgment).getTotalAmount();
        return RepaymentResultResponse.builder()
                .paidAmount(paidAmount)
                .paidAt(paidAt)
                .loanPrincipalBalance(loanAccount.getLoanPrincipalBalance())
                .loanStatus(loanAccount.getLoanStatusId())
                .remainingRepayableAmount(remainingRepayableAmount)
                .build();
    }
}
