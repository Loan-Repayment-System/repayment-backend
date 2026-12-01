package com.repayment.batch.scheduler;

import com.repayment.domain.failure.service.ProcessingFailureService;
import com.repayment.domain.repayment.dto.response.CollectionRequestResponse;
import com.repayment.domain.repayment.mapper.CollectionRequestMapper;
import com.repayment.domain.repayment.service.CollectionRetryService;
import com.repayment.global.code.CollectionRequestStatus;
import com.repayment.global.code.FailureResult;
import com.repayment.global.code.FailureType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;

@ExtendWith(MockitoExtension.class)
@DisplayName("미확정 집금 재처리 스케줄 실행")
class CollectionRetrySchedulerTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime CLOCK_TIME = LocalDateTime.of(2026, 10, 17, 10, 0, 0, 789_000_000);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 17, 10, 0, 0);
    private static final CollectionRequestResponse REQUEST_A = request(1L, CollectionRequestStatus.REQUESTED);
    private static final CollectionRequestResponse REQUEST_B = request(2L, CollectionRequestStatus.REQUESTED);

    @Mock
    private CollectionRequestMapper collectionRequestMapper;

    @Mock
    private CollectionRetryService collectionRetryService;

    @Mock
    private ProcessingFailureService processingFailureService;

    private CollectionRetryScheduler scheduler;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(CLOCK_TIME.atZone(SEOUL).toInstant(), SEOUL);
        scheduler = new CollectionRetryScheduler(collectionRequestMapper, collectionRetryService,
                processingFailureService, clock);
    }

    @Nested
    @DisplayName("재처리 대상이 있을 때")
    class 대상_있음 {

        @Test
        @DisplayName("10:00:00.789에 실행하면 10:00:00으로 대상 A, B를 조회하고 A → B 순서로 각각 10:00:00에 재처리한다")
        void 조회한_순서대로_재처리한다() {
            // given
            given(collectionRequestMapper.findRetryTargets(NOW)).willReturn(List.of(REQUEST_A, REQUEST_B));

            // when
            scheduler.run();

            // then
            InOrder inOrder = inOrder(collectionRetryService);
            then(collectionRetryService).should(inOrder).retry(REQUEST_A, NOW);
            then(collectionRetryService).should(inOrder).retry(REQUEST_B, NOW);
        }

        @Test
        @DisplayName("요청 상태인 A의 재처리가 예외여도 밖으로 던지지 않고 A를 집금 결과 미확정·그 건만 건너뜀으로 기록한 뒤 B를 재처리한다")
        void 한_건이_실패해도_기록하고_다음_건을_재처리한다() {
            // given
            given(collectionRequestMapper.findRetryTargets(NOW)).willReturn(List.of(REQUEST_A, REQUEST_B));
            IllegalStateException failed = new IllegalStateException("DB 오류");
            willThrow(failed).given(collectionRetryService).retry(REQUEST_A, NOW);

            // when
            Throwable thrown = catchThrowable(scheduler::run);

            // then
            assertThat(thrown).isNull();
            then(processingFailureService).should().recordCollectionRequestFailed(
                    FailureType.COLLECTION_RESULT_PENDING, FailureResult.ITEM_SKIPPED, 10L, 1L, failed);
            then(collectionRetryService).should().retry(REQUEST_B, NOW);
        }

        @Test
        @DisplayName("집금 완료 상태인 A의 재처리가 예외면 상환 반영 실패·그 건만 건너뜀으로 기록한다")
        void 집금_완료_상태면_상환_반영_실패로_기록한다() {
            // given
            CollectionRequestResponse collected = request(1L, CollectionRequestStatus.COLLECTED);
            given(collectionRequestMapper.findRetryTargets(NOW)).willReturn(List.of(collected));
            IllegalStateException failed = new IllegalStateException("DB 오류");
            willThrow(failed).given(collectionRetryService).retry(collected, NOW);

            // when
            scheduler.run();

            // then
            then(processingFailureService).should().recordCollectionRequestFailed(
                    FailureType.REPAYMENT_REFLECTION_FAILED, FailureResult.ITEM_SKIPPED, 10L, 1L, failed);
        }
    }

    @Nested
    @DisplayName("재처리 대상이 없을 때")
    class 대상_없음 {

        @Test
        @DisplayName("재처리하지 않는다")
        void 재처리하지_않는다() {
            // given
            given(collectionRequestMapper.findRetryTargets(NOW)).willReturn(List.of());

            // when
            scheduler.run();

            // then
            then(collectionRetryService).shouldHaveNoInteractions();
        }
    }

    private static CollectionRequestResponse request(Long collectionRequestId, CollectionRequestStatus status) {
        return CollectionRequestResponse.builder()
                .collectionRequestId(collectionRequestId)
                .loanAccountId(10L)
                .collectionRequestStatusId(status)
                .build();
    }
}
