package com.repayment.batch.listener;

import com.repayment.domain.acceleration.exception.LoanAccelerationNotFoundException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAbortedException;
import com.repayment.domain.repayment.exception.CollectionResultPendingException;
import com.repayment.domain.repayment.mapper.AutoDebitRepaymentJobFailureMapper;
import com.repayment.global.code.AutoDebitRepaymentFailureReason;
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
import org.springframework.batch.core.step.skip.SkipLimitExceededException;
import org.springframework.batch.item.Chunk;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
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
        @DisplayName("Reader가 DB 서버 중단으로 실패했으면 실행 7·12/1·대상 대출 조회 실패로 남긴다")
        void 대상_대출_조회_실패로_남긴다() {
            // given
            listener.onReadError(new DataAccessResourceFailureException("DB 서버 중단"));

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailureReason.TARGET_READ_FAILED);
        }

        @Test
        @DisplayName("Processor가 DB 서버 중단으로 실패했으면 갚을 금액 계산 중 DB 오류로 남긴다")
        void 갚을_금액_계산_중_DB_오류로_남긴다() {
            // given
            listener.onProcessError(1L, new DataAccessResourceFailureException("DB 서버 중단"));

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailureReason.REPAYABLE_AMOUNT_DB_ERROR);
        }

        @Test
        @DisplayName("Processor가 IllegalArgumentException으로 실패했으면 코드와 DB 불일치로 남긴다")
        void 코드와_DB_불일치로_남긴다() {
            // given
            listener.onProcessError(1L, new IllegalArgumentException("알 수 없는 대출 판정 상태 id: 99"));

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailureReason.CODE_DATA_MISMATCH);
        }

        @Test
        @DisplayName("Processor가 대출 데이터 불일치로 실패하고 Step 실패 예외에 SkipLimitExceededException이 있으면 대출 데이터 불일치 초과로 남긴다")
        void 대출_데이터_불일치_초과로_남긴다() {
            // given
            LoanAccelerationNotFoundException inconsistency = new LoanAccelerationNotFoundException(1L);
            listener.onProcessError(1L, inconsistency);
            StepExecution stepExecution = stepExecution(BatchStatus.FAILED);
            stepExecution.addFailureException(new SkipLimitExceededException(100, inconsistency));

            // when
            listener.afterStep(stepExecution);

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailureReason.DATA_INCONSISTENCY_LIMIT_EXCEEDED);
        }

        @Test
        @DisplayName("Processor가 NullPointerException으로 실패했으면 알 수 없음으로 남긴다")
        void 그_밖의_Processor_예외는_알_수_없음으로_남긴다() {
            // given
            listener.onProcessError(1L, new NullPointerException());

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailureReason.UNKNOWN);
        }

        @Test
        @DisplayName("Writer가 응답 없음을 원인으로 중단 예외를 던졌으면 펌뱅킹 응답 없음으로 남긴다")
        void 응답_없음이면_펌뱅킹_응답_없음으로_남긴다() {
            // given
            CollectionResultPendingException pending = new CollectionResultPendingException("20261201000003");
            listener.onWriteError(new AutoDebitRepaymentAbortedException(3L, pending), Chunk.of());

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailureReason.FIRMBANKING_NOT_RESPONDING);
        }

        @Test
        @DisplayName("Writer가 커넥션 획득 실패를 원인으로 중단 예외를 던졌으면 집금 요청 저장 실패로 남긴다")
        void DB_오류면_집금_요청_저장_실패로_남긴다() {
            // given
            CannotCreateTransactionException failed = new CannotCreateTransactionException("커넥션 획득 실패");
            listener.onWriteError(new AutoDebitRepaymentAbortedException(1L, failed), Chunk.of());

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailureReason.COLLECTION_REQUEST_SAVE_FAILED);
        }

        @Test
        @DisplayName("받은 실패가 없으면 알 수 없음으로 남긴다")
        void 받은_실패가_없으면_알_수_없음으로_남긴다() {
            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailureReason.UNKNOWN);
        }

        @Test
        @DisplayName("Processor가 DB 서버 중단으로 실패한 뒤 chunk 처리를 마쳤으면 지난 실패를 지우고 알 수 없음으로 남긴다")
        void 처리를_마친_chunk의_실패는_남기지_않는다() {
            // given
            listener.onProcessError(1L, new DataAccessResourceFailureException("DB 서버 중단"));
            listener.afterChunk(null);

            // when
            listener.afterStep(stepExecution(BatchStatus.FAILED));

            // then
            then(autoDebitRepaymentJobFailureMapper).should().insertJobFailure(JOB_EXECUTION_ID, BUSINESS_DATE,
                    AutoDebitRepaymentFailureReason.UNKNOWN);
        }

        @Test
        @DisplayName("저장이 DB 오류로 실패해도 예외를 던지지 않고 에러 로그를 남긴다")
        void 저장에_실패해도_예외를_던지지_않는다(CapturedOutput output) {
            // given
            given(autoDebitRepaymentJobFailureMapper.insertJobFailure(any(), any(), any()))
                    .willThrow(new DataAccessResourceFailureException("DB 서버 중단"));

            // when
            Throwable thrown = catchThrowable(() -> listener.afterStep(stepExecution(BatchStatus.FAILED)));

            // then
            assertThat(thrown).isNull();
            assertThat(output.getOut())
                    .contains("ERROR")
                    .contains("자동 이체 상환 Job 실패 기록 저장 실패 jobExecutionId=7");
        }

        // 파티션 여러 개가 함께 실패하면 두 번째 파티션부터 JobExecution마다 1행 제약에 걸린다.
        @Test
        @DisplayName("같은 JobExecution의 실패 기록이 이미 있으면 예외를 던지지 않고 Step 이름과 실패 이유를 경고 로그로 남긴다")
        void 이미_기록이_있으면_경고_로그를_남긴다(CapturedOutput output) {
            // given
            CollectionResultPendingException pending = new CollectionResultPendingException("20261201000003");
            listener.onWriteError(new AutoDebitRepaymentAbortedException(3L, pending), Chunk.of());
            given(autoDebitRepaymentJobFailureMapper.insertJobFailure(any(), any(), any()))
                    .willThrow(new DuplicateKeyException("Duplicate entry '7'"));

            // when
            Throwable thrown = catchThrowable(() -> listener.afterStep(
                    stepExecution("autoDebitRepaymentStep:partition3", BatchStatus.FAILED)));

            // then
            assertThat(thrown).isNull();
            assertThat(output.getOut())
                    .contains("WARN")
                    .contains("jobExecutionId=7 stepName=autoDebitRepaymentStep:partition3 failureReason=FIRMBANKING_NOT_RESPONDING")
                    .doesNotContain("ERROR");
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
        return stepExecution("autoDebitRepaymentStep", status);
    }

    private static StepExecution stepExecution(String stepName, BatchStatus status) {
        JobExecution jobExecution = new JobExecution(new JobInstance(1L, "autoDebitRepaymentJob"), JOB_EXECUTION_ID,
                new JobParametersBuilder().addLocalDate("businessDate", BUSINESS_DATE).toJobParameters());
        StepExecution stepExecution = new StepExecution(stepName, jobExecution);
        stepExecution.setStatus(status);
        return stepExecution;
    }
}
