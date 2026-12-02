package com.repayment.domain.failure.service;

import com.repayment.domain.failure.dto.response.ProcessingFailureResponse;
import com.repayment.domain.failure.mapper.ProcessingFailureMapper;
import com.repayment.global.code.FailureResult;
import com.repayment.global.code.FailureType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
@DisplayName("처리 실패 기록")
class ProcessingFailureServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime CLOCK_TIME = LocalDateTime.of(2026, 12, 1, 9, 0, 30, 789_000_000);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 9, 0, 30);

    @Mock
    private ProcessingFailureMapper processingFailureMapper;

    private ProcessingFailureService processingFailureService;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(CLOCK_TIME.atZone(SEOUL).toInstant(), SEOUL);
        processingFailureService = new ProcessingFailureService(processingFailureMapper, clock);
    }

    @Nested
    @DisplayName("실패를 기록할 때")
    class 기록 {

        @Test
        @DisplayName("09:00:30.789에 실행 7·대출 1의 갚을 금액 계산 실패를 메시지 x 예외로 기록하면 Job 실패·실행 7·대출 1·사유 x·예외 클래스·기준일 12/1·발생 09:00:30으로 저장하고 회차·집금 요청은 비운다")
        void Job_실패를_기록한다() {
            // given
            IllegalStateException cause = new IllegalStateException("x");

            // when
            processingFailureService.recordJobFailed(FailureType.REPAYABLE_AMOUNT_CALCULATION_FAILED, 1L, 7L, cause);

            // then
            ProcessingFailureResponse saved = captureSaved();
            assertThat(saved.getFailureTypeId()).isEqualTo(FailureType.REPAYABLE_AMOUNT_CALCULATION_FAILED);
            assertThat(saved.getFailureResultId()).isEqualTo(FailureResult.JOB_FAILED);
            assertThat(saved.getBatchJobExecutionId()).isEqualTo(7L);
            assertThat(saved.getReason()).isEqualTo("x");
            assertThat(saved.getExceptionClass()).isEqualTo(IllegalStateException.class.getName());
            assertThat(saved.getBusinessDate()).isEqualTo(LocalDate.of(2026, 12, 1));
            assertThat(saved.getOccurredAt()).isEqualTo(NOW);
            assertThat(saved.getLoanAccountId()).isEqualTo(1L);
            assertThat(saved.getRepaymentScheduleId()).isNull();
            assertThat(saved.getCollectionRequestId()).isNull();
        }

        @Test
        @DisplayName("대출 1의 갚을 금액 계산 실패를 기록하면 그 건만 건너뜀·대출 1로 저장한다")
        void 대출_skip을_기록한다() {
            // when
            processingFailureService.recordLoanSkipped(FailureType.REPAYABLE_AMOUNT_CALCULATION_FAILED, 1L,
                    new IllegalStateException("x"));

            // then
            ProcessingFailureResponse saved = captureSaved();
            assertThat(saved.getFailureTypeId()).isEqualTo(FailureType.REPAYABLE_AMOUNT_CALCULATION_FAILED);
            assertThat(saved.getFailureResultId()).isEqualTo(FailureResult.ITEM_SKIPPED);
            assertThat(saved.getLoanAccountId()).isEqualTo(1L);
            assertThat(saved.getCollectionRequestId()).isNull();
            assertThat(saved.getBatchJobExecutionId()).isNull();
        }

        @Test
        @DisplayName("대출 1·집금 요청 5의 상환 반영 실패를 재처리 중단으로 기록하면 그 결과·대출 1·집금 요청 5로 저장한다")
        void 집금_요청_실패를_기록한다() {
            // when
            processingFailureService.recordCollectionRequestFailed(FailureType.REPAYMENT_REFLECTION_FAILED,
                    FailureResult.RETRY_STOPPED, 1L, 5L, new IllegalStateException("x"));

            // then
            ProcessingFailureResponse saved = captureSaved();
            assertThat(saved.getFailureTypeId()).isEqualTo(FailureType.REPAYMENT_REFLECTION_FAILED);
            assertThat(saved.getFailureResultId()).isEqualTo(FailureResult.RETRY_STOPPED);
            assertThat(saved.getLoanAccountId()).isEqualTo(1L);
            assertThat(saved.getCollectionRequestId()).isEqualTo(5L);
        }
    }

    @Nested
    @DisplayName("사유를 채울 때")
    class 사유 {

        @Test
        @DisplayName("예외 메시지가 없으면 사유를 실패 지점 이름인 '상환 반영 실패'로 채운다")
        void 메시지가_없으면_지점_이름으로_채운다() {
            // when
            processingFailureService.recordLoanSkipped(FailureType.REPAYMENT_REFLECTION_FAILED, 1L,
                    new IllegalStateException());

            // then
            assertThat(captureSaved().getReason()).isEqualTo("상환 반영 실패");
        }

        @Test
        @DisplayName("예외 메시지가 1,001자면 사유를 앞 1,000자로 자른다")
        void 메시지가_1000자를_넘으면_자른다() {
            // given
            String message = "가".repeat(1000) + "나";

            // when
            processingFailureService.recordLoanSkipped(FailureType.REPAYMENT_REQUEST_FAILED, 1L,
                    new IllegalStateException(message));

            // then
            assertThat(captureSaved().getReason()).isEqualTo("가".repeat(1000));
        }
    }

    @Nested
    @DisplayName("저장이 실패할 때")
    class 저장_실패 {

        @Test
        @DisplayName("DB 오류로 저장하지 못해도 예외를 던지지 않는다")
        void 예외를_던지지_않는다() {
            // given
            given(processingFailureMapper.insertProcessingFailure(any()))
                    .willThrow(new DataAccessResourceFailureException("DB 서버 중단"));

            // when
            Throwable thrown = catchThrowable(() -> processingFailureService.recordJobFailed(
                    FailureType.AUTO_DEBIT_TARGET_READ_FAILED, null, 7L, new IllegalStateException("x")));

            // then
            assertThat(thrown).isNull();
        }
    }

    private ProcessingFailureResponse captureSaved() {
        ArgumentCaptor<ProcessingFailureResponse> captor = ArgumentCaptor.forClass(ProcessingFailureResponse.class);
        then(processingFailureMapper).should().insertProcessingFailure(captor.capture());
        return captor.getValue();
    }
}
