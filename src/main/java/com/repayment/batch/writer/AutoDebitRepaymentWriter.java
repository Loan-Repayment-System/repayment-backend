package com.repayment.batch.writer;

import com.repayment.domain.failure.service.ProcessingFailureService;
import com.repayment.domain.repayment.dto.response.AutoDebitTargetResponse;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAbortedException;
import com.repayment.domain.repayment.exception.CollectionFailedException;
import com.repayment.domain.repayment.exception.CollectionResultPendingException;
import com.repayment.domain.repayment.exception.RepaymentExceedsRepayableAmountException;
import com.repayment.domain.repayment.exception.RepaymentReflectionPendingException;
import com.repayment.domain.repayment.service.RepaymentService;
import com.repayment.global.code.FailureType;
import com.repayment.global.code.RepaymentChannel;
import com.repayment.global.exception.BusinessException;
import com.repayment.global.exception.CollectionRejectedException;
import com.repayment.global.exception.DataInconsistencyException;
import com.repayment.global.util.TransientDatabaseErrors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.item.Chunk;
import org.springframework.batch.item.ItemWriter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 대출마다 갚을 금액 전액을 자동 상환으로 상환한다. 상환은 집금 앞뒤로 트랜잭션을 스스로 나눈다.
 * 한 대출이 실패해도 나머지 대출은 계속 상환한다. DB 장애이거나 펌뱅킹 응답 없음이 이어질 때만 예외를 던져 Job을 멈춘다.
 *
 * <ul>
 *   <li>갚을 금액 초과: Processor 계산 뒤 고객이 일부를 먼저 갚았다. 남은 갚을 금액으로 한 번 더 상환한다.</li>
 *   <li>일시적 DB 오류: 상환 모듈이 다시 시도하고도 실패했으므로 Job을 멈춘다.</li>
 *   <li>집금 결과 확인 중이 연속 pendingCollectionLimit건: 펌뱅킹이 응답하지 못하는 상태로 보고 Job을 멈춘다.
 *       남은 대출마다 응답을 기다리며 요청 상태의 집금 요청을 쌓지 않게 한다.</li>
 *   <li>담당자가 확인해야 할 실패: 처리 실패를 기록하고 다음 대출로 넘어간다.
 *       고객 계좌 문제가 아닌 거절, 대출 데이터 불일치, 업무 예외가 아닌 예상하지 못한 예외가 해당한다.</li>
 *   <li>그 밖: 갚을 금액 없음, 상환 진행 중, 고객 계좌 문제로 인한 거절처럼 담당자가 할 일이 없으므로 경고 로그만 남긴다.</li>
 * </ul>
 * 연속 횟수는 Step 실행마다 0에서 시작하고 chunk를 넘어 이어진다.
 * 성공·거절·반영 중이면 펌뱅킹이 응답한 것이므로 0으로 되돌리고, 펌뱅킹까지 가지 않은 실패는 그대로 둔다.
 */
@Slf4j
@Component
@StepScope
public class AutoDebitRepaymentWriter implements ItemWriter<AutoDebitTargetResponse> {

    private final RepaymentService repaymentService;
    private final ProcessingFailureService processingFailureService;
    private final int pendingCollectionLimit;

    private int consecutivePendingCollections;

    public AutoDebitRepaymentWriter(RepaymentService repaymentService,
                                    ProcessingFailureService processingFailureService,
                                    @Value("${auto-debit-repayment.pending-collection-limit}")
                                    int pendingCollectionLimit) {
        this.repaymentService = repaymentService;
        this.processingFailureService = processingFailureService;
        this.pendingCollectionLimit = pendingCollectionLimit;
    }

    @Override
    public void write(Chunk<? extends AutoDebitTargetResponse> targets) {
        for (AutoDebitTargetResponse target : targets) {
            repay(target.getLoanAccountId(), target.getAmount());
        }
    }

    private void repay(Long loanAccountId, BigDecimal amount) {
        try {
            repaymentService.repay(loanAccountId, amount, RepaymentChannel.AUTO);
            consecutivePendingCollections = 0;
        } catch (RepaymentExceedsRepayableAmountException e) {
            log.info("자동 이체 상환 금액을 남은 갚을 금액으로 다시 상환 loanAccountId={} amount={} repayableAmount={}",
                    loanAccountId, amount, e.getRepayableAmount());
            repayRemaining(loanAccountId, e.getRepayableAmount());
        } catch (RuntimeException e) {
            handleFailure(loanAccountId, amount, e);
        }
    }

    // 다시 초과로 거절되어도 더 하지 않는다. 남은 금액은 다음 실행에서 상환한다.
    private void repayRemaining(Long loanAccountId, BigDecimal amount) {
        try {
            repaymentService.repay(loanAccountId, amount, RepaymentChannel.AUTO);
            consecutivePendingCollections = 0;
        } catch (RuntimeException e) {
            handleFailure(loanAccountId, amount, e);
        }
    }

    private void handleFailure(Long loanAccountId, BigDecimal amount, RuntimeException e) {
        if (isDatabaseFailure(e)) {
            throw new AutoDebitRepaymentAbortedException(loanAccountId, e);
        }
        countFirmbankingResponse(loanAccountId, e);
        if (e instanceof CollectionFailedException) {
            processingFailureService.recordLoanSkipped(FailureType.COLLECTION_REJECTED, loanAccountId, e);
        } else if (e instanceof DataInconsistencyException || !(e instanceof BusinessException)) {
            processingFailureService.recordLoanSkipped(FailureType.REPAYMENT_REQUEST_FAILED, loanAccountId, e);
        } else {
            log.warn("자동 이체 상환 실패 loanAccountId={} amount={}", loanAccountId, amount, e);
        }
    }

    private void countFirmbankingResponse(Long loanAccountId, RuntimeException e) {
        if (e instanceof CollectionResultPendingException) {
            consecutivePendingCollections++;
            if (consecutivePendingCollections >= pendingCollectionLimit) {
                throw new AutoDebitRepaymentAbortedException(loanAccountId, e);
            }
        } else if (e instanceof CollectionRejectedException || e instanceof RepaymentReflectionPendingException) {
            consecutivePendingCollections = 0;
        }
    }

    // 잠금 획득 실패는 상환 모듈이 상환 진행 중으로 바꿔 던지므로 여기 오지 않는다.
    private static boolean isDatabaseFailure(RuntimeException e) {
        return TransientDatabaseErrors.matches(e);
    }
}
