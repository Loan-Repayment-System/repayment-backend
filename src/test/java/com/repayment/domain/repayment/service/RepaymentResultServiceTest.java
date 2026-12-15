package com.repayment.domain.repayment.service;

import com.repayment.domain.loan.dto.response.LoanAccountStatusResponse;
import com.repayment.domain.loan.mapper.LoanAccountMapper;
import com.repayment.domain.loan.mapper.LoanStatusJudgmentMapper;
import com.repayment.domain.repayment.dto.response.RepayableAmountResponse;
import com.repayment.domain.repayment.dto.response.RepaymentResultResponse;
import com.repayment.global.code.LoanJudgmentStatus;
import com.repayment.global.code.LoanStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
@DisplayName("상환 결과 조회")
class RepaymentResultServiceTest {

    private static final long LOAN_ACCOUNT_ID = 10L;
    private static final BigDecimal AMOUNT = new BigDecimal("30000");
    private static final LocalDateTime PAID_AT = LocalDateTime.of(2026, 10, 16, 14, 30, 15);
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 16);

    @Mock
    private LoanAccountMapper loanAccountMapper;

    @Mock
    private LoanStatusJudgmentMapper loanStatusJudgmentMapper;

    @Mock
    private RepayableAmountService repayableAmountService;

    private RepaymentResultService repaymentResultService;

    @BeforeEach
    void setUp() {
        repaymentResultService = new RepaymentResultService(loanAccountMapper, loanStatusJudgmentMapper,
                repayableAmountService);
    }

    @Test
    @DisplayName("상환 뒤 원금잔액 9,000,000원·정상·갚을 금액 10,000원이면 30,000원, 14:30:15, 9,000,000원, NORMAL, 10,000원을 돌려준다")
    void 상환_뒤_상태로_결과를_채운다() {
        // given
        givenResult("9000000", LoanStatus.NORMAL, LoanJudgmentStatus.NORMAL, "10000");

        // when
        RepaymentResultResponse result = repaymentResultService.read(LOAN_ACCOUNT_ID, AMOUNT, PAID_AT, TODAY);

        // then
        assertThat(result.getPaidAmount()).isEqualByComparingTo("30000");
        assertThat(result.getPaidAt()).isEqualTo(PAID_AT);
        assertThat(result.getLoanPrincipalBalance()).isEqualByComparingTo("9000000");
        assertThat(result.getLoanStatus()).isEqualTo(LoanStatus.NORMAL);
        assertThat(result.getRemainingRepayableAmount()).isEqualByComparingTo("10000");
    }

    @Test
    @DisplayName("상환 뒤 판정이 2 완제면 완제 판정으로 갚을 금액을 계산해 남은 갚을 금액 0원, 원금잔액 0원, PAID_OFF를 돌려준다")
    void 상환_뒤_판정으로_남은_금액을_계산한다() {
        // given
        givenResult("0", LoanStatus.PAID_OFF, LoanJudgmentStatus.PAID_OFF, "0");

        // when
        RepaymentResultResponse result = repaymentResultService.read(LOAN_ACCOUNT_ID, AMOUNT, PAID_AT, TODAY);

        // then
        then(repayableAmountService).should().calculate(LOAN_ACCOUNT_ID, LoanJudgmentStatus.PAID_OFF);
        assertThat(result.getRemainingRepayableAmount()).isEqualByComparingTo("0");
        assertThat(result.getLoanPrincipalBalance()).isEqualByComparingTo("0");
        assertThat(result.getLoanStatus()).isEqualTo(LoanStatus.PAID_OFF);
    }

    // 상환을 마친 뒤 읽는 원금잔액·대출 상태와, 상환 뒤 판정으로 계산한 갚을 금액
    private void givenResult(String principalBalance, LoanStatus loanStatus, LoanJudgmentStatus latestJudgment,
                             String repayableAmount) {
        given(loanAccountMapper.findLoanAccountStatus(LOAN_ACCOUNT_ID))
                .willReturn(Optional.of(new LoanAccountStatusResponse(new BigDecimal(principalBalance), loanStatus)));
        given(loanStatusJudgmentMapper.findLatestJudgmentStatus(LOAN_ACCOUNT_ID)).willReturn(Optional.of(latestJudgment));
        given(repayableAmountService.calculate(LOAN_ACCOUNT_ID, latestJudgment))
                .willReturn(new RepayableAmountResponse(new BigDecimal(repayableAmount), List.of()));
    }
}
