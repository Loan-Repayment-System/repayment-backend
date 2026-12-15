package com.repayment.batch.launcher;

import com.repayment.domain.repayment.dto.response.AutoDebitRepaymentRunResponse;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAlreadyCompletedException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAlreadyRunningException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentExecutionNotFoundException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentFailedException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentPastBusinessDateException;
import com.repayment.domain.repayment.mapper.AutoDebitRepaymentJobFailureMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobInstance;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.repository.JobInstanceAlreadyCompleteException;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
@DisplayName("자동 이체 상환 Job 실행")
class AutoDebitRepaymentJobRunnerTest {

    // 서울 2026-10-17 09:00 = UTC 2026-10-17 00:00
    private static final Clock NINE_IN_SEOUL = Clock.fixed(Instant.parse("2026-10-17T00:00:00Z"), ZoneId.of("Asia/Seoul"));

    // 서울 2026-10-17 00:00 = UTC 2026-10-16 15:00
    private static final Clock MIDNIGHT_IN_SEOUL = Clock.fixed(Instant.parse("2026-10-16T15:00:00Z"), ZoneId.of("Asia/Seoul"));

    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 10, 17);

    @Mock
    private JobLauncher jobLauncher;

    @Mock
    private Job autoDebitRepaymentJob;

    @Mock
    private JobExplorer jobExplorer;

    @Mock
    private AutoDebitRepaymentJobFailureMapper autoDebitRepaymentJobFailureMapper;

    @Nested
    @DisplayName("스케줄로 실행할 때")
    class 스케줄_실행 {

        @Test
        @DisplayName("서울 10/17 09:00(UTC 10/17 00:00)이면 기준일 10/17, 요청 시각 10/17 09:00으로 자동 이체 상환 Job을 실행한다")
        void 서울_날짜를_기준일로_Job을_실행한다() throws Exception {
            // given
            AutoDebitRepaymentJobRunner runner = newRunner();
            ArgumentCaptor<JobParameters> parameters = ArgumentCaptor.forClass(JobParameters.class);

            // when
            runner.run();

            // then
            then(jobLauncher).should().run(eq(autoDebitRepaymentJob), parameters.capture());
            assertThat(parameters.getValue().getLocalDate("businessDate")).isEqualTo(BUSINESS_DATE);
            assertThat(parameters.getValue().getLocalDateTime("requestedAt"))
                    .isEqualTo(LocalDateTime.of(2026, 10, 17, 9, 0));
        }
    }

    @Nested
    @DisplayName("수동으로 실행할 때")
    class 수동_실행 {

        @Test
        @DisplayName("Job이 완료되고 대출 3건을 읽어 2건 출금을 시도했으면 기준일 10/17, 읽음 3, 시도 2를 돌려준다")
        void 완료되면_기준일과_건수를_돌려준다() throws Exception {
            // given
            AutoDebitRepaymentJobRunner runner = newRunner();
            JobExecution completed = execution(BatchStatus.COMPLETED);
            StepExecution step = completed.createStepExecution("autoDebitRepaymentStep");
            step.setReadCount(3);
            step.setWriteCount(2);
            given(jobLauncher.run(eq(autoDebitRepaymentJob), any())).willReturn(completed);

            // when
            AutoDebitRepaymentRunResponse result = runner.runManually();

            // then
            assertThat(result.getBusinessDate()).isEqualTo(BUSINESS_DATE);
            assertThat(result.getReadCount()).isEqualTo(3);
            assertThat(result.getAttemptedCount()).isEqualTo(2);
        }

        @Test
        @DisplayName("관리 Step이 읽음 4, 시도 3이고 파티션 2개가 읽음 2·2, 시도 1·2면 파티션 건수를 더하지 않고 읽음 4, 시도 3을 돌려준다")
        void 파티션_건수를_두_번_세지_않는다() throws Exception {
            // given
            AutoDebitRepaymentJobRunner runner = newRunner();
            JobExecution completed = execution(BatchStatus.COMPLETED);
            StepExecution manager = completed.createStepExecution("autoDebitRepaymentStep");
            manager.setReadCount(4);
            manager.setWriteCount(3);
            StepExecution partition0 = completed.createStepExecution("autoDebitRepaymentWorkerStep:partition0");
            partition0.setReadCount(2);
            partition0.setWriteCount(1);
            StepExecution partition1 = completed.createStepExecution("autoDebitRepaymentWorkerStep:partition1");
            partition1.setReadCount(2);
            partition1.setWriteCount(2);
            given(jobLauncher.run(eq(autoDebitRepaymentJob), any())).willReturn(completed);

            // when
            AutoDebitRepaymentRunResponse result = runner.runManually();

            // then
            assertThat(result.getReadCount()).isEqualTo(4);
            assertThat(result.getAttemptedCount()).isEqualTo(3);
        }

        @Test
        @DisplayName("IllegalStateException으로 Job이 실패하면 그 예외를 원인으로 자동 이체 상환 실패를 던진다")
        void Job이_실패하면_자동_이체_상환_실패를_던진다() throws Exception {
            // given
            AutoDebitRepaymentJobRunner runner = newRunner();
            IllegalStateException cause = new IllegalStateException("예상하지 못한 오류");
            JobExecution failed = execution(BatchStatus.FAILED);
            failed.addFailureException(cause);
            given(jobLauncher.run(eq(autoDebitRepaymentJob), any())).willReturn(failed);

            // when
            Throwable thrown = catchThrowable(runner::runManually);

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentFailedException.class).hasCause(cause);
        }

        @Test
        @DisplayName("JobLauncher가 실행을 거절해 JobExecutionAlreadyRunningException을 던지면 그 예외를 원인으로 자동 이체 상환 실패를 던진다")
        void 실행이_거절되면_자동_이체_상환_실패로_감싼다() throws Exception {
            // given
            AutoDebitRepaymentJobRunner runner = newRunner();
            JobExecutionAlreadyRunningException cause = new JobExecutionAlreadyRunningException("이미 실행 중");
            given(jobLauncher.run(eq(autoDebitRepaymentJob), any())).willThrow(cause);

            // when
            Throwable thrown = catchThrowable(runner::runManually);

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentFailedException.class).hasCause(cause);
        }
    }

    @Nested
    @DisplayName("기준일 10/17의 JobExecution 8이 FAILED이고 같은 JobInstance에 JobExecution 7도 있을 때 재시작하면")
    class 재시작 {

        private static final JobInstance AUTO_DEBIT_INSTANCE = new JobInstance(3L, "autoDebitRepaymentJob");
        private static final JobParameters FAILED_PARAMETERS = new JobParametersBuilder()
                .addLocalDate("businessDate", BUSINESS_DATE)
                .addLocalDateTime("requestedAt", LocalDateTime.of(2026, 10, 17, 9, 0))
                .toJobParameters();

        private AutoDebitRepaymentJobRunner runner;

        @BeforeEach
        void setUp() {
            runner = newRunner();
            given(autoDebitRepaymentJob.getName()).willReturn("autoDebitRepaymentJob");
            given(jobExplorer.getJobExecution(8L))
                    .willReturn(new JobExecution(AUTO_DEBIT_INSTANCE, 8L, FAILED_PARAMETERS));
        }

        @Test
        @DisplayName("JobExecution 8의 Job 파라미터(기준일 10/17, 요청 시각 10/17 09:00) 그대로 Job을 실행한다")
        void 같은_Job_파라미터로_실행한다() throws Exception {
            // given
            given(jobLauncher.run(eq(autoDebitRepaymentJob), any())).willReturn(restarted(BatchStatus.COMPLETED));
            given(jobExplorer.getJobExecutions(AUTO_DEBIT_INSTANCE)).willReturn(List.of());

            // when
            runner.restartManually(8L);

            // then
            then(jobLauncher).should().run(autoDebitRepaymentJob, FAILED_PARAMETERS);
        }

        @Test
        @DisplayName("새 JobExecution 9가 완료되면 [7, 8, 9]를 '재시작 완료 jobExecutionId=9'로 해결 표시하고 기준일 10/17, 읽음 3, 시도 2를 돌려준다")
        void 완료되면_같은_JobInstance의_실패_기록을_해결_표시한다() throws Exception {
            // given
            JobExecution completed = restarted(BatchStatus.COMPLETED);
            StepExecution step = completed.createStepExecution("autoDebitRepaymentStep");
            step.setReadCount(3);
            step.setWriteCount(2);
            given(jobLauncher.run(eq(autoDebitRepaymentJob), any())).willReturn(completed);
            given(jobExplorer.getJobExecutions(AUTO_DEBIT_INSTANCE)).willReturn(List.of(
                    new JobExecution(AUTO_DEBIT_INSTANCE, 9L, FAILED_PARAMETERS),
                    new JobExecution(AUTO_DEBIT_INSTANCE, 8L, FAILED_PARAMETERS),
                    new JobExecution(AUTO_DEBIT_INSTANCE, 7L, FAILED_PARAMETERS)));

            // when
            AutoDebitRepaymentRunResponse result = runner.restartManually(8L);

            // then
            then(autoDebitRepaymentJobFailureMapper).should().updateResolvedByBatchJobExecutionIds(
                    List.of(9L, 8L, 7L), LocalDateTime.of(2026, 10, 17, 9, 0), "재시작 완료 jobExecutionId=9");
            assertThat(result.getBusinessDate()).isEqualTo(BUSINESS_DATE);
            assertThat(result.getReadCount()).isEqualTo(3);
            assertThat(result.getAttemptedCount()).isEqualTo(2);
        }

        @Test
        @DisplayName("새 JobExecution 9가 IllegalStateException으로 실패하면 그 예외를 원인으로 자동 이체 상환 실패를 던지고 해결 표시하지 않는다")
        void 재시작이_실패하면_해결_표시하지_않는다() throws Exception {
            // given
            IllegalStateException cause = new IllegalStateException("예상하지 못한 오류");
            JobExecution failed = restarted(BatchStatus.FAILED);
            failed.addFailureException(cause);
            given(jobLauncher.run(eq(autoDebitRepaymentJob), any())).willReturn(failed);

            // when
            Throwable thrown = catchThrowable(() -> runner.restartManually(8L));

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentFailedException.class).hasCause(cause);
            then(autoDebitRepaymentJobFailureMapper).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("새 JobExecution 9가 완료됐는데 해결 표시가 DB 오류로 실패해도 예외 없이 기준일 10/17을 돌려준다")
        void 해결_표시가_실패해도_성공으로_응답한다() throws Exception {
            // given
            given(jobLauncher.run(eq(autoDebitRepaymentJob), any())).willReturn(restarted(BatchStatus.COMPLETED));
            given(jobExplorer.getJobExecutions(AUTO_DEBIT_INSTANCE)).willReturn(List.of());
            given(autoDebitRepaymentJobFailureMapper.updateResolvedByBatchJobExecutionIds(anyList(), any(), any()))
                    .willThrow(new DataAccessResourceFailureException("DB 연결 실패"));

            // when
            AutoDebitRepaymentRunResponse result = runner.restartManually(8L);

            // then
            assertThat(result.getBusinessDate()).isEqualTo(BUSINESS_DATE);
        }

        @Test
        @DisplayName("JobLauncher가 JobInstanceAlreadyCompleteException을 던지면 이미 완료된 실행이라는 예외를 던진다")
        void 이미_완료된_JobInstance면_거부한다() throws Exception {
            // given
            given(jobLauncher.run(eq(autoDebitRepaymentJob), any()))
                    .willThrow(new JobInstanceAlreadyCompleteException("이미 완료"));

            // when
            Throwable thrown = catchThrowable(() -> runner.restartManually(8L));

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentAlreadyCompletedException.class);
        }

        @Test
        @DisplayName("JobLauncher가 JobExecutionAlreadyRunningException을 던지면 아직 실행 중이라는 예외를 던진다")
        void 실행_중인_JobInstance면_거부한다() throws Exception {
            // given
            given(jobLauncher.run(eq(autoDebitRepaymentJob), any()))
                    .willThrow(new JobExecutionAlreadyRunningException("이미 실행 중"));

            // when
            Throwable thrown = catchThrowable(() -> runner.restartManually(8L));

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentAlreadyRunningException.class);
        }

        private JobExecution restarted(BatchStatus status) {
            JobExecution execution = new JobExecution(AUTO_DEBIT_INSTANCE, 9L, FAILED_PARAMETERS);
            execution.setStatus(status);
            return execution;
        }
    }

    @Nested
    @DisplayName("재시작할 JobExecution이 자동 이체 상환 Job의 것이 아닐 때")
    class 재시작할_JobExecution이_아님 {

        @Test
        @DisplayName("JobExecution 99가 없으면 실행을 찾지 못했다는 예외를 던지고 Job을 실행하지 않는다")
        void 없는_JobExecution이면_거부한다() throws Exception {
            // given
            AutoDebitRepaymentJobRunner runner = newRunner();

            // when
            Throwable thrown = catchThrowable(() -> runner.restartManually(99L));

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentExecutionNotFoundException.class);
            then(jobLauncher).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("JobExecution 5가 dailyClosingJob의 것이면 실행을 찾지 못했다는 예외를 던지고 Job을 실행하지 않는다")
        void 다른_Job의_JobExecution이면_거부한다() throws Exception {
            // given
            AutoDebitRepaymentJobRunner runner = newRunner();
            given(autoDebitRepaymentJob.getName()).willReturn("autoDebitRepaymentJob");
            given(jobExplorer.getJobExecution(5L)).willReturn(
                    new JobExecution(new JobInstance(1L, "dailyClosingJob"), 5L, new JobParameters()));

            // when
            Throwable thrown = catchThrowable(() -> runner.restartManually(5L));

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentExecutionNotFoundException.class);
            then(jobLauncher).shouldHaveNoInteractions();
        }
    }

    @Nested
    @DisplayName("재시작할 JobExecution 6의 기준일이 10/16으로 지났을 때")
    class 재시작할_JobExecution의_기준일이_지남 {

        private static final JobParameters PAST_PARAMETERS = new JobParametersBuilder()
                .addLocalDate("businessDate", LocalDate.of(2026, 10, 16))
                .addLocalDateTime("requestedAt", LocalDateTime.of(2026, 10, 16, 16, 0))
                .toJobParameters();

        @BeforeEach
        void setUp() {
            given(autoDebitRepaymentJob.getName()).willReturn("autoDebitRepaymentJob");
            given(jobExplorer.getJobExecution(6L)).willReturn(
                    new JobExecution(new JobInstance(2L, "autoDebitRepaymentJob"), 6L, PAST_PARAMETERS));
        }

        @Test
        @DisplayName("오늘이 10/17 09:00이면 기준일이 지났다는 예외를 던지고 Job을 실행하지 않는다")
        void 지난_기준일이면_거부한다() {
            // given
            AutoDebitRepaymentJobRunner runner = newRunner();

            // when
            Throwable thrown = catchThrowable(() -> runner.restartManually(6L));

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentPastBusinessDateException.class);
            then(jobLauncher).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("오늘이 10/17 00:00(자정 직후)이어도 기준일이 지났다는 예외를 던지고 Job을 실행하지 않는다")
        void 자정이_지나면_지난_기준일로_본다() {
            // given
            AutoDebitRepaymentJobRunner runner = new AutoDebitRepaymentJobRunner(jobLauncher, autoDebitRepaymentJob,
                    jobExplorer, autoDebitRepaymentJobFailureMapper, MIDNIGHT_IN_SEOUL);

            // when
            Throwable thrown = catchThrowable(() -> runner.restartManually(6L));

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentPastBusinessDateException.class);
            then(jobLauncher).shouldHaveNoInteractions();
        }
    }

    private AutoDebitRepaymentJobRunner newRunner() {
        return new AutoDebitRepaymentJobRunner(jobLauncher, autoDebitRepaymentJob, jobExplorer,
                autoDebitRepaymentJobFailureMapper, NINE_IN_SEOUL);
    }

    private static JobExecution execution(BatchStatus status) {
        JobExecution execution = new JobExecution(1L);
        execution.setStatus(status);
        return execution;
    }
}
