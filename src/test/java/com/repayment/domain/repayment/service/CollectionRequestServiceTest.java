package com.repayment.domain.repayment.service;

import com.repayment.domain.failure.service.ProcessingFailureService;
import com.repayment.domain.loan.exception.LoanAlreadyPaidOffException;
import com.repayment.domain.repayment.dto.response.CollectionRequestResponse;
import com.repayment.domain.repayment.dto.response.RepayableAmountResponse;
import com.repayment.domain.repayment.dto.response.RepaymentEligibilityResponse;
import com.repayment.domain.repayment.exception.CollectionRequestNotCollectedException;
import com.repayment.domain.repayment.exception.CollectionResultPendingException;
import com.repayment.domain.repayment.exception.RepaymentAmountLeftOverException;
import com.repayment.domain.repayment.exception.RepaymentInProgressException;
import com.repayment.domain.repayment.mapper.CollectionRequestMapper;
import com.repayment.global.code.CollectionRequestStatus;
import com.repayment.global.code.FailureResult;
import com.repayment.global.code.FailureType;
import com.repayment.global.code.LoanJudgmentStatus;
import com.repayment.global.code.RepaymentChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.CannotAcquireLockException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
@DisplayName("집금 요청 저장")
class CollectionRequestServiceTest {

    private static final long LOAN_ACCOUNT_ID = 10L;
    private static final long COLLECTION_REQUEST_ID = 300L;
    private static final BigDecimal AMOUNT = new BigDecimal("30000");
    private static final LocalDateTime SENT_AT = LocalDateTime.of(2026, 10, 17, 14, 30, 15);
    private static final LocalDate SEND_DATE = LocalDate.of(2026, 10, 17);

    @Mock
    private RepaymentEligibilityService repaymentEligibilityService;

    @Mock
    private TelegramNoService telegramNoService;

    @Mock
    private CollectionRequestMapper collectionRequestMapper;

    @Mock
    private ProcessingFailureService processingFailureService;

    @InjectMocks
    private CollectionRequestService collectionRequestService;

    @Nested
    @DisplayName("상환 가능 확인을 통과할 때")
    class 상환_가능_확인_통과 {

        @Test
        @DisplayName("처리 중인 상환이 없으면 요청 상태 · 10/17 · 전문번호 7 · 999 / 200-000-000001 · 30,000원 · 다음 시도 14:31:15로 1건 저장하고 돌려준다")
        void 처리_중인_상환이_없으면_집금_요청을_저장한다() {
            // given
            givenEligible();
            given(collectionRequestMapper.existsInProgressByLoanAccountId(LOAN_ACCOUNT_ID)).willReturn(false);
            given(telegramNoService.next(SEND_DATE)).willReturn(7);

            // when
            CollectionRequestResponse result = create();

            // then
            ArgumentCaptor<CollectionRequestResponse> captor = ArgumentCaptor.forClass(CollectionRequestResponse.class);
            then(collectionRequestMapper).should().insertCollectionRequest(captor.capture());
            CollectionRequestResponse saved = captor.getValue();
            assertThat(result).isSameAs(saved);
            assertThat(saved.getLoanAccountId()).isEqualTo(LOAN_ACCOUNT_ID);
            assertThat(saved.getRepaymentChannelId()).isEqualTo(RepaymentChannel.CUSTOMER);
            assertThat(saved.getCollectionRequestStatusId()).isEqualTo(CollectionRequestStatus.REQUESTED);
            assertThat(saved.getSendDate()).isEqualTo(SEND_DATE);
            assertThat(saved.getTelegramNo()).isEqualTo(7);
            assertThat(saved.getSentAt()).isEqualTo(SENT_AT);
            assertThat(saved.getWithdrawalBankCode()).isEqualTo("999");
            assertThat(saved.getWithdrawalAccountNo()).isEqualTo("200-000-000001");
            assertThat(saved.getAmount()).isEqualByComparingTo(AMOUNT);
            assertThat(saved.getNextRetryAt()).isEqualTo(LocalDateTime.of(2026, 10, 17, 14, 31, 15));
        }

        @Test
        @DisplayName("처리 중인 상환이 있으면 처리 중인 상환 있음 예외를 던지고, 채번하지 않고 저장하지 않는다")
        void 처리_중인_상환이_있으면_거절한다() {
            // given
            givenEligible();
            given(collectionRequestMapper.existsInProgressByLoanAccountId(LOAN_ACCOUNT_ID)).willReturn(true);

            // when
            Throwable thrown = catchThrowable(() -> create());

            // then
            assertThat(thrown).isInstanceOf(RepaymentInProgressException.class);
            then(telegramNoService).shouldHaveNoInteractions();
            then(collectionRequestMapper).should(never()).insertCollectionRequest(any());
        }
    }

    @Nested
    @DisplayName("상환 가능 확인에서 거절될 때")
    class 상환_가능_확인_거절 {

        @Test
        @DisplayName("완제 예외를 그대로 던지고, 처리 중인 상환 확인 · 채번 · 저장을 하지 않는다")
        void 확인_예외를_그대로_던진다() {
            // given
            given(repaymentEligibilityService.check(LOAN_ACCOUNT_ID, AMOUNT, SEND_DATE))
                    .willThrow(new LoanAlreadyPaidOffException(LOAN_ACCOUNT_ID));

            // when
            Throwable thrown = catchThrowable(() -> create());

            // then
            assertThat(thrown).isInstanceOf(LoanAlreadyPaidOffException.class);
            then(collectionRequestMapper).shouldHaveNoInteractions();
            then(telegramNoService).shouldHaveNoInteractions();
        }
    }

    @Nested
    @DisplayName("상환 완료로 바꿀 때")
    class 상환_완료로_변경 {

        @Test
        @DisplayName("집금 완료 → 상환 완료 변경이 1행이면 예외 없이 끝난다")
        void 한_행이_바뀌면_끝난다() {
            // given
            given(collectionRequestMapper.updateCollectionRequestStatus(COLLECTION_REQUEST_ID,
                    CollectionRequestStatus.COLLECTED, CollectionRequestStatus.COMPLETED)).willReturn(1);

            // when
            Throwable thrown = catchThrowable(() -> collectionRequestService.markCompleted(COLLECTION_REQUEST_ID));

            // then
            assertThat(thrown).isNull();
        }

        @Test
        @DisplayName("집금 완료 → 상환 완료 변경이 0행이면 다른 곳에서 먼저 반영한 것이라 집금 완료 상태 아님 예외를 던진다")
        void 바뀐_행이_없으면_예외를_던진다() {
            // given
            given(collectionRequestMapper.updateCollectionRequestStatus(COLLECTION_REQUEST_ID,
                    CollectionRequestStatus.COLLECTED, CollectionRequestStatus.COMPLETED)).willReturn(0);

            // when
            Throwable thrown = catchThrowable(() -> collectionRequestService.markCompleted(COLLECTION_REQUEST_ID));

            // then
            assertThat(thrown).isInstanceOf(CollectionRequestNotCollectedException.class);
        }
    }

    @Nested
    @DisplayName("재요청 시도를 기록할 때")
    class 재요청_시도_기록 {

        private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 17, 10, 0);

        private static final CollectionResultPendingException PENDING =
                new CollectionResultPendingException("20261017000007");

        @Test
        @DisplayName("지금까지 시도 0번이면 다음 시도 시각을 1분 뒤인 10:01로 바꾸고 처리 실패는 기록하지 않는다")
        void 첫_간격은_1분이다() {
            // when
            collectionRequestService.recordRetryAttempt(retryTarget(0), FailureType.COLLECTION_RESULT_PENDING,
                    PENDING, NOW);

            // then
            then(collectionRequestMapper).should()
                    .updateRetryAttempt(COLLECTION_REQUEST_ID, LocalDateTime.of(2026, 10, 17, 10, 1));
            then(processingFailureService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("지금까지 시도 4번이면 다음 시도 시각을 16분 뒤인 10:16으로 바꾸고, 상한 5번에 이르러 넘겨받은 집금 결과 미확정으로 재처리 중단을 기록한다")
        void 시도할수록_간격이_두_배로_늘어나고_상한에_이르면_기록한다() {
            // when
            collectionRequestService.recordRetryAttempt(retryTarget(4), FailureType.COLLECTION_RESULT_PENDING,
                    PENDING, NOW);

            // then
            then(collectionRequestMapper).should()
                    .updateRetryAttempt(COLLECTION_REQUEST_ID, LocalDateTime.of(2026, 10, 17, 10, 16));
            then(processingFailureService).should().recordCollectionRequestFailed(
                    FailureType.COLLECTION_RESULT_PENDING, FailureResult.RETRY_STOPPED,
                    LOAN_ACCOUNT_ID, COLLECTION_REQUEST_ID, PENDING);
        }

        private CollectionRequestResponse retryTarget(int retryCount) {
            return CollectionRequestResponse.builder()
                    .collectionRequestId(COLLECTION_REQUEST_ID)
                    .loanAccountId(LOAN_ACCOUNT_ID)
                    .retryCount(retryCount)
                    .build();
        }
    }

    @Nested
    @DisplayName("상환 반영 실패가 데이터 오류인지 볼 때")
    class 반영_데이터_오류_판단 {

        @Test
        @DisplayName("충당하고 1,000원이 남은 충당 잔여 예외면 데이터 오류다")
        void 충당_잔여는_데이터_오류다() {
            // when
            boolean result = collectionRequestService.isReflectionDataError(
                    new RepaymentAmountLeftOverException(LOAN_ACCOUNT_ID, new BigDecimal("1000")));

            // then
            assertThat(result).isTrue();
        }

        @Test
        @DisplayName("잠금 획득 실패면 일시적 DB 오류라 데이터 오류가 아니다")
        void 잠금_획득_실패는_데이터_오류가_아니다() {
            // when
            boolean result = collectionRequestService.isReflectionDataError(new CannotAcquireLockException("NOWAIT"));

            // then
            assertThat(result).isFalse();
        }

        @Test
        @DisplayName("집금 완료 아님 예외면 다른 곳에서 먼저 반영한 것이라 데이터 오류가 아니다")
        void 집금_완료_아님은_데이터_오류가_아니다() {
            // when
            boolean result = collectionRequestService.isReflectionDataError(
                    new CollectionRequestNotCollectedException(COLLECTION_REQUEST_ID));

            // then
            assertThat(result).isFalse();
        }
    }

    @Nested
    @DisplayName("재처리를 멈출 때")
    class 재처리_멈춤 {

        @Test
        @DisplayName("집금 요청 1건의 재처리를 멈추면 그 요청의 시도 횟수를 상한으로 올리고 상환 반영 실패로 재처리 중단을 기록한다")
        void 시도_횟수를_상한으로_올리고_기록한다() {
            // given
            CollectionRequestResponse request = CollectionRequestResponse.builder()
                    .collectionRequestId(COLLECTION_REQUEST_ID)
                    .loanAccountId(LOAN_ACCOUNT_ID)
                    .sendDate(SEND_DATE)
                    .telegramNo(7)
                    .build();
            IllegalStateException cause = new IllegalStateException("반영 실패");

            // when
            collectionRequestService.stopRetry(request, cause);

            // then
            then(collectionRequestMapper).should().updateRetryCountToLimit(COLLECTION_REQUEST_ID);
            then(processingFailureService).should().recordCollectionRequestFailed(
                    FailureType.REPAYMENT_REFLECTION_FAILED, FailureResult.RETRY_STOPPED,
                    LOAN_ACCOUNT_ID, COLLECTION_REQUEST_ID, cause);
        }
    }

    private void givenEligible() {
        given(repaymentEligibilityService.check(LOAN_ACCOUNT_ID, AMOUNT, SEND_DATE)).willReturn(
                new RepaymentEligibilityResponse("999", "200-000-000001", LoanJudgmentStatus.NORMAL,
                        new RepayableAmountResponse(AMOUNT, List.of())));
    }

    private CollectionRequestResponse create() {
        return collectionRequestService.create(LOAN_ACCOUNT_ID, AMOUNT, RepaymentChannel.CUSTOMER, SENT_AT);
    }
}
