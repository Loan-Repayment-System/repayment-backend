package com.repayment.batch.listener;

import com.repayment.domain.failure.service.ProcessingFailureService;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAbortedException;
import com.repayment.domain.repayment.exception.CollectionResultPendingException;
import com.repayment.global.code.FailureType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.item.Chunk;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
@DisplayName("자동 이체 상환 실패 기록 Listener")
class AutoDebitRepaymentFailureListenerTest {

    private static final long JOB_EXECUTION_ID = 7L;

    @Mock
    private ProcessingFailureService processingFailureService;

    @InjectMocks
    private AutoDebitRepaymentFailureListener listener;

    @Nested
    @DisplayName("Step이 실패로 끝날 때")
    class Step_실패 {

        @Test
        @DisplayName("대상 조회가 실패했으면 실행 7을 대상 조회 실패·Job 실패로 대출 없이 그 예외와 함께 기록한다")
        void 대상_조회_실패로_기록한다() {
            // given
            DataAccessResourceFailureException failed = new DataAccessResourceFailureException("DB 서버 중단");
            listener.onReadError(failed);

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(processingFailureService).should()
                    .recordJobFailed(FailureType.AUTO_DEBIT_TARGET_READ_FAILED, null, JOB_EXECUTION_ID, failed);
        }

        @Test
        @DisplayName("대출 1의 갚을 금액 계산이 실패했으면 갚을 금액 계산 실패·Job 실패·대출 1로 기록한다")
        void 갚을_금액_계산_실패로_기록한다() {
            // given
            DataAccessResourceFailureException failed = new DataAccessResourceFailureException("DB 서버 중단");
            listener.onProcessError(1L, failed);

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(processingFailureService).should()
                    .recordJobFailed(FailureType.REPAYABLE_AMOUNT_CALCULATION_FAILED, 1L, JOB_EXECUTION_ID, failed);
        }

        @Test
        @DisplayName("Writer가 대출 3에서 응답 없음을 원인으로 중단 예외를 던졌으면 집금 결과 미확정·Job 실패·대출 3으로 그 원인 예외와 함께 기록한다")
        void 응답_없음으로_중단되면_집금_결과_미확정으로_기록한다() {
            // given
            CollectionResultPendingException pending = new CollectionResultPendingException("20261201000003");
            listener.onWriteError(new AutoDebitRepaymentAbortedException(3L, pending), Chunk.of());

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(processingFailureService).should()
                    .recordJobFailed(FailureType.COLLECTION_RESULT_PENDING, 3L, JOB_EXECUTION_ID, pending);
        }

        @Test
        @DisplayName("Writer가 대출 1에서 커넥션 획득 실패를 원인으로 중단 예외를 던졌으면 상환 요청 실패·Job 실패·대출 1로 기록한다")
        void DB_오류로_중단되면_상환_요청_실패로_기록한다() {
            // given
            CannotCreateTransactionException failed = new CannotCreateTransactionException("커넥션 획득 실패");
            listener.onWriteError(new AutoDebitRepaymentAbortedException(1L, failed), Chunk.of());

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(processingFailureService).should()
                    .recordJobFailed(FailureType.REPAYMENT_REQUEST_FAILED, 1L, JOB_EXECUTION_ID, failed);
        }

        @Test
        @DisplayName("받은 실패 없이 실패했으면 배치 중단·Job 실패로 대출 없이 Step의 실패 예외와 함께 기록한다")
        void 받은_실패가_없으면_배치_중단으로_기록한다() {
            // given
            StepExecution stepExecution = stepExecution(BatchStatus.FAILED);
            IllegalStateException failed = new IllegalStateException("메타 테이블 갱신 실패");
            stepExecution.addFailureException(failed);

            // when
            listener.afterStep(stepExecution);

            // then
            then(processingFailureService).should()
                    .recordJobFailed(FailureType.BATCH_ABORTED, null, JOB_EXECUTION_ID, failed);
        }
    }

    @Nested
    @DisplayName("Step이 완료될 때")
    class Step_완료 {

        @Test
        @DisplayName("갚을 금액 계산 실패가 있었어도 다시 계산해 완료되었으면 기록하지 않는다")
        void 기록하지_않는다() {
            // given
            listener.onProcessError(1L, new DataAccessResourceFailureException("DB 서버 중단"));

            // when
            listener.afterStep(stepExecution(BatchStatus.COMPLETED));

            // then
            then(processingFailureService).shouldHaveNoInteractions();
        }
    }

    @Nested
    @DisplayName("대출을 skip할 때")
    class skip {

        @Test
        @DisplayName("대출 2를 skip하면 갚을 금액 계산 실패·그 건만 건너뜀·대출 2로 기록한다")
        void 그_대출을_기록한다() {
            // given
            IllegalStateException failed = new IllegalStateException("기한이익상실 기록 없음");

            // when
            listener.onSkipInProcess(2L, failed);

            // then
            then(processingFailureService).should()
                    .recordLoanSkipped(FailureType.REPAYABLE_AMOUNT_CALCULATION_FAILED, 2L, failed);
        }
    }

    private static StepExecution stepExecution(BatchStatus status) {
        StepExecution stepExecution = new StepExecution("autoDebitRepaymentStep", new JobExecution(JOB_EXECUTION_ID));
        stepExecution.setStatus(status);
        return stepExecution;
    }
}
