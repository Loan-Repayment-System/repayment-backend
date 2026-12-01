package com.repayment.domain.repayment.service;

import com.repayment.domain.failure.service.ProcessingFailureService;
import com.repayment.domain.repayment.dto.response.CollectionRequestResponse;
import com.repayment.domain.repayment.dto.response.RepaymentEligibilityResponse;
import com.repayment.domain.repayment.exception.CollectionRequestNotCollectedException;
import com.repayment.domain.repayment.exception.RepaymentInProgressException;
import com.repayment.domain.repayment.mapper.CollectionRequestMapper;
import com.repayment.global.code.CollectionRequestStatus;
import com.repayment.global.code.FailureResult;
import com.repayment.global.code.FailureType;
import com.repayment.global.code.RepaymentChannel;
import com.repayment.global.util.TransientDatabaseErrors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 집금 요청을 저장하고 상태를 바꾼다. 집금 요청의 상태는 여기서만 바꾼다.
 * 상태는 직전 상태일 때만 바꿔, 같은 요청이 두 번 반영되지 않게 한다.
 */
@Service
@RequiredArgsConstructor
public class CollectionRequestService {

    // 재처리 대상 조회가 이 횟수에 이른 건을 더 가져오지 않는다.
    public static final int MAX_RETRY_COUNT = 5;

    // 요청 처리 중 즉시 재요청이 끝난 뒤에 배치가 잡도록 늦춘다.
    private static final Duration FIRST_RETRY_DELAY = Duration.ofMinutes(1);

    private final RepaymentEligibilityService repaymentEligibilityService;
    private final TelegramNoService telegramNoService;
    private final CollectionRequestMapper collectionRequestMapper;
    private final ProcessingFailureService processingFailureService;

    /**
     * 상환 가능 확인 → 처리 중인 상환 확인 → 채번 → 집금 요청 저장을 한 트랜잭션으로 하고 커밋한다.
     * 확인이 잡은 대출 잠금은 커밋할 때 풀리므로, 같은 대출의 동시 요청은 앞 요청이 저장한 집금 요청을 보고 거절된다.
     * 대출 잠금은 기다리지 않는다. 잡혀 있으면 잠금 획득 실패로 끝나고, 상환 모듈이 잠시 뒤 다시 시도한다.
     * 처리 중인 상환 확인은 상환 반영도 부르는 상환 가능 확인에 넣지 않는다. 반영 중인 자기 요청에 걸리기 때문이다.
     */
    @Transactional
    public CollectionRequestResponse create(Long loanAccountId, BigDecimal amount, RepaymentChannel channel,
                                            LocalDateTime sentAt) {
        LocalDate sendDate = sentAt.toLocalDate();
        RepaymentEligibilityResponse eligibility = repaymentEligibilityService.check(loanAccountId, amount, sendDate);
        rejectIfInProgress(loanAccountId);
        int telegramNo = telegramNoService.next(sendDate);

        CollectionRequestResponse request = CollectionRequestResponse.builder()
                .loanAccountId(loanAccountId)
                .repaymentChannelId(channel)
                .collectionRequestStatusId(CollectionRequestStatus.REQUESTED)
                .sendDate(sendDate)
                .telegramNo(telegramNo)
                .sentAt(sentAt)
                .withdrawalBankCode(eligibility.getRepaymentBankCode())
                .withdrawalAccountNo(eligibility.getRepaymentAccountNo())
                .amount(amount)
                .nextRetryAt(sentAt.plus(FIRST_RETRY_DELAY))
                .build();
        collectionRequestMapper.insertCollectionRequest(request);
        return request;
    }

    public void markCollected(Long collectionRequestId) {
        collectionRequestMapper.updateCollectionRequestStatus(collectionRequestId,
                CollectionRequestStatus.REQUESTED, CollectionRequestStatus.COLLECTED);
    }

    public void markFailed(Long collectionRequestId) {
        collectionRequestMapper.updateCollectionRequestStatus(collectionRequestId,
                CollectionRequestStatus.REQUESTED, CollectionRequestStatus.FAILED);
    }

    /**
     * 상환 반영 트랜잭션 안에서 불러, 반영이 롤백되면 함께 롤백된다.
     * 바뀐 행이 없으면 다른 곳에서 먼저 반영한 것이므로 예외를 던져 이번 반영을 롤백한다.
     */
    public void markCompleted(Long collectionRequestId) {
        int updated = collectionRequestMapper.updateCollectionRequestStatus(collectionRequestId,
                CollectionRequestStatus.COLLECTED, CollectionRequestStatus.COMPLETED);
        if (updated == 0) {
            throw new CollectionRequestNotCollectedException(collectionRequestId);
        }
    }

    /**
     * 시도 횟수를 1 올리고, 다음 시도 시각을 now + 2^(지금까지 시도 횟수)분으로 바꾼다. 간격은 1 → 2 → 4 → 8 → 16분으로 늘어난다.
     * 이번 기록으로 상한에 이르면 더는 재처리하지 않으므로 담당자가 확인하도록 처리 실패를 기록한다.
     * 실패 지점은 부르는 쪽이 넘긴다. 집금에 성공한 뒤 반영에 실패하면 넘겨받은 요청의 상태는 아직 요청이기 때문이다.
     */
    public void recordRetryAttempt(CollectionRequestResponse request, FailureType failureType, RuntimeException cause,
                                   LocalDateTime now) {
        LocalDateTime nextRetryAt = now.plusMinutes((long) Math.pow(2, request.getRetryCount()));
        collectionRequestMapper.updateRetryAttempt(request.getCollectionRequestId(), nextRetryAt);
        if (request.getRetryCount() + 1 == MAX_RETRY_COUNT) {
            processingFailureService.recordCollectionRequestFailed(failureType, FailureResult.RETRY_STOPPED,
                    request.getLoanAccountId(), request.getCollectionRequestId(), cause);
        }
    }

    /**
     * 상환 반영 실패가 다시 해도 같은 실패로 끝나는 데이터 오류인지 본다.
     * 일시적 DB 오류는 다시 하면 나아질 수 있고, 집금 완료 아님은 다른 곳에서 먼저 반영해 멈출 재처리가 없으므로 데이터 오류가 아니다.
     */
    public boolean isReflectionDataError(RuntimeException cause) {
        return !TransientDatabaseErrors.matches(cause) && !(cause instanceof CollectionRequestNotCollectedException);
    }

    /**
     * 시도 횟수를 상한으로 올려 재처리하지 않고, 담당자가 확인하도록 처리 실패를 기록한다.
     * 집금 완료 상태는 그대로 두어 그 대출의 새 상환은 계속 막는다.
     */
    public void stopRetry(CollectionRequestResponse request, RuntimeException cause) {
        collectionRequestMapper.updateRetryCountToLimit(request.getCollectionRequestId());
        processingFailureService.recordCollectionRequestFailed(FailureType.REPAYMENT_REFLECTION_FAILED,
                FailureResult.RETRY_STOPPED, request.getLoanAccountId(), request.getCollectionRequestId(), cause);
    }

    private void rejectIfInProgress(Long loanAccountId) {
        if (collectionRequestMapper.existsInProgressByLoanAccountId(loanAccountId)) {
            throw new RepaymentInProgressException(loanAccountId);
        }
    }
}
