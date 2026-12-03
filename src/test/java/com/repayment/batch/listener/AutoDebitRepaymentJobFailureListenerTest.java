package com.repayment.batch.listener;

import com.repayment.domain.repayment.exception.AutoDebitRepaymentAbortedException;
import com.repayment.domain.repayment.exception.CollectionResultPendingException;
import com.repayment.domain.repayment.mapper.AutoDebitRepaymentJobFailureMapper;
import com.repayment.global.code.AutoDebitRepaymentFailurePoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobInstance;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.item.Chunk;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
@DisplayName("자동 이체 상환 Job 실패 기록 Listener")
class AutoDebitRepaymentJobFailureListenerTest {

    private static final long JOB_EXECUTION_ID = 7L;
    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 1);

    @Mock
    private AutoDebitRepaymentJobFailureMapper autoDebitRepaymentJobFailureMapper;

    @InjectMocks
    private AutoDebitRepaymentJobFailureListener listener;

    @Nested
    @DisplayName("Step이 실패로 끝날 때")
    class Step_실패 {

        @Test
        @DisplayName("대상 조회가 실패했으면 실행 7·12/1·대상 조회·대출 없음으로 남긴다")
        void 대상_조회로_남긴다() {
            // given
            listener.onReadError(new DataAccessResourceFailureException("DB 서버 중단"));

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.TARGET_READ, null);
        }

        @Test
        @DisplayName("대출 1의 갚을 금액 계산이 실패했으면 갚을 금액 계산·대출 1로 남긴다")
        void 갚을_금액_계산으로_남긴다() {
            // given
            listener.onProcessError(1L, new DataAccessResourceFailureException("DB 서버 중단"));

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.REPAYABLE_AMOUNT_CALCULATION, 1L);
        }

        @Test
        @DisplayName("Writer가 대출 3에서 응답 없음을 원인으로 중단 예외를 던졌으면 집금 결과 미확정·대출 3으로 남긴다")
        void 응답_없음이면_집금_결과_미확정으로_남긴다() {
            // given
            CollectionResultPendingException pending = new CollectionResultPendingException("20261201000003");
            listener.onWriteError(new AutoDebitRepaymentAbortedException(3L, pending), Chunk.of());

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.COLLECTION_RESULT_PENDING, 3L);
        }

        @Test
        @DisplayName("Writer가 대출 1에서 커넥션 획득 실패를 원인으로 중단 예외를 던졌으면 상환 요청·대출 1로 남긴다")
        void DB_오류면_상환_요청으로_남긴다() {
            // given
            CannotCreateTransactionException failed = new CannotCreateTransactionException("커넥션 획득 실패");
            listener.onWriteError(new AutoDebitRepaymentAbortedException(1L, failed), Chunk.of());

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.REPAYMENT_REQUEST, 1L);
        }

        @Test
        @DisplayName("받은 실패가 없으면 알 수 없음·대출 없음으로 남긴다")
        void 받은_실패가_없으면_알_수_없음으로_남긴다() {
            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.UNKNOWN, null);
        }

        @Test
        @DisplayName("대출 1의 갚을 금액 계산이 실패한 뒤 chunk 처리를 마쳤으면 지난 실패를 지우고 알 수 없음·대출 없음으로 남긴다")
        void 처리를_마친_chunk의_실패는_남기지_않는다() {
            // given
            listener.onProcessError(1L, new DataAccessResourceFailureException("DB 서버 중단"));
            listener.afterChunk(null);

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailurePoint.UNKNOWN, null);
        }

        @Test
        @DisplayName("저장이 DB 오류로 실패해도 예외를 던지지 않는다")
        void 저장에_실패해도_예외를_던지지_않는다() {
            // given
            given(autoDebitRepaymentJobFailureMapper.insertJobFailure(any(), any(), any(), any()))
                    .willThrow(new DataAccessResourceFailureException("DB 서버 중단"));

            // when
            Throwable thrown = catchThrowable(() -> listener.afterStep(stepExecution(BatchStatus.FAILED)));

            // then
            assertThat(thrown).isNull();
        }
    }

    @Nested
    @DisplayName("Step이 완료될 때")
    class Step_완료 {

        @Test
        @DisplayName("갚을 금액 계산 실패가 있었어도 다시 계산해 완료되었으면 남기지 않는다")
        void 남기지_않는다() {
            // given
            listener.onProcessError(1L, new DataAccessResourceFailureException("DB 서버 중단"));

            // when
            listener.afterStep(stepExecution(BatchStatus.COMPLETED));

            // then
            then(autoDebitRepaymentJobFailureMapper).shouldHaveNoInteractions();
        }
    }

    private static StepExecution stepExecution(BatchStatus status) {
        JobExecution jobExecution = new JobExecution(new JobInstance(1L, "autoDebitRepaymentJob"), JOB_EXECUTION_ID,
                new JobParametersBuilder().addLocalDate("businessDate", BUSINESS_DATE).toJobParameters());
        StepExecution stepExecution = new StepExecution("autoDebitRepaymentStep", jobExecution);
        stepExecution.setStatus(status);
        return stepExecution;
    }
}
