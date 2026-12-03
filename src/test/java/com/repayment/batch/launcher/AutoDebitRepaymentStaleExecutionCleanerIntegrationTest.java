package com.repayment.batch.launcher;

import com.repayment.TestcontainersConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실행 기록은 JobRepository로 직접 만든다. JobRepository가 트랜잭션을 스스로 열어 @Transactional로 롤백할 수 없으므로,
 * 테스트마다 Job 실패 기록을 지우고 실행 중으로 남긴 실행을 끝낸다.
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
@DisplayName("실행 중으로 남은 자동 이체 상환 실행 정리")
class AutoDebitRepaymentStaleExecutionCleanerIntegrationTest {

    private static final String AUTO_DEBIT_REPAYMENT_JOB = "autoDebitRepaymentJob";
    private static final String AUTO_DEBIT_REPAYMENT_STEP = "autoDebitRepaymentStep";
    private static final String DAILY_CLOSING_JOB = "dailyClosingJob";
    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 3);
    private static final int UNKNOWN = 5;

    @Autowired
    private AutoDebitRepaymentStaleExecutionCleaner cleaner;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private JobExplorer jobExplorer;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<JobExecution> leftRunning = new ArrayList<>();

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM auto_debit_repayment_job_failure");
    }

    @AfterEach
    void tearDown() {
        for (JobExecution execution : leftRunning) {
            JobExecution latest = jobExplorer.getJobExecution(execution.getId());
            if (latest.isRunning()) {
                finish(latest, BatchStatus.FAILED);
            }
        }
        jdbcTemplate.update("DELETE FROM auto_debit_repayment_job_failure");
    }

    @Nested
    @DisplayName("자동 이체 상환 실행 1개와 그 Step이 실행 중으로 남았을 때")
    class 자동_이체_상환_실행이_실행_중 {

        private JobExecution execution;

        @BeforeEach
        void setUp() throws Exception {
            execution = startExecution(AUTO_DEBIT_REPAYMENT_JOB);
            startStep(execution);
        }

        @Test
        @DisplayName("정리하면 실행과 Step이 모두 FAILED가 되고 종료 시각이 채워진다")
        void 실행과_Step을_실패로_바꾼다() {
            // when
            cleaner.cleanUp();

            // then
            JobExecution cleaned = jobExplorer.getJobExecution(execution.getId());
            assertThat(cleaned.getStatus()).isEqualTo(BatchStatus.FAILED);
            assertThat(cleaned.getEndTime()).isNotNull();
            assertThat(cleaned.getStepExecutions())
                    .singleElement()
                    .satisfies(step -> {
                        assertThat(step.getStatus()).isEqualTo(BatchStatus.FAILED);
                        assertThat(step.getEndTime()).isNotNull();
                    });
        }

        @Test
        @DisplayName("정리하면 그 실행 ID, 기준일 12/3, 실패 지점 알 수 없음, 대출 NULL로 Job 실패 기록 1행을 남긴다")
        void Job_실패를_알_수_없음으로_남긴다() {
            // when
            cleaner.cleanUp();

            // then
            List<Map<String, Object>> rows = findJobFailures();
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(((Number) row.get("batch_job_execution_id")).longValue()).isEqualTo(execution.getId());
                assertThat(row.get("business_date").toString()).isEqualTo("2026-12-03");
                assertThat(((Number) row.get("auto_debit_repayment_failure_point_id")).intValue()).isEqualTo(UNKNOWN);
                assertThat(row.get("loan_account_id")).isNull();
            });
        }
    }

    @Nested
    @DisplayName("자동 이체 상환 실행이 모두 끝났을 때")
    class 자동_이체_상환_실행이_모두_끝남 {

        @Test
        @DisplayName("COMPLETED 1개, FAILED 1개면 정리해도 두 실행 모두 바뀌지 않고 Job 실패 기록도 남기지 않는다")
        void 끝난_실행은_바꾸지_않는다() throws Exception {
            // given
            JobExecution completed = startExecution(AUTO_DEBIT_REPAYMENT_JOB);
            finish(completed, BatchStatus.COMPLETED);
            JobExecution failed = startExecution(AUTO_DEBIT_REPAYMENT_JOB);
            finish(failed, BatchStatus.FAILED);

            // when
            cleaner.cleanUp();

            // then
            assertThat(jobExplorer.getJobExecution(completed.getId()).getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(jobExplorer.getJobExecution(failed.getId()).getStatus()).isEqualTo(BatchStatus.FAILED);
            assertThat(findJobFailures()).isEmpty();
        }
    }

    @Nested
    @DisplayName("일마감 Job 실행이 실행 중으로 남았을 때")
    class 다른_Job_실행이_실행_중 {

        @Test
        @DisplayName("정리해도 일마감 실행은 STARTED 그대로이고 Job 실패 기록도 남기지 않는다")
        void 다른_Job은_바꾸지_않는다() throws Exception {
            // given
            JobExecution dailyClosing = startExecution(DAILY_CLOSING_JOB);

            // when
            cleaner.cleanUp();

            // then
            assertThat(jobExplorer.getJobExecution(dailyClosing.getId()).getStatus()).isEqualTo(BatchStatus.STARTED);
            assertThat(findJobFailures()).isEmpty();
        }
    }

    // 실행 시각을 파라미터에 넣어 다른 테스트의 실행과 겹치지 않게 한다.
    private JobExecution startExecution(String jobName) throws Exception {
        JobExecution execution = jobRepository.createJobExecution(jobName, new JobParametersBuilder()
                .addLocalDate("businessDate", BUSINESS_DATE)
                .addLocalDateTime("requestedAt", LocalDateTime.now())
                .toJobParameters());
        execution.setStatus(BatchStatus.STARTED);
        execution.setStartTime(LocalDateTime.now());
        jobRepository.update(execution);
        leftRunning.add(execution);
        return execution;
    }

    private void startStep(JobExecution execution) {
        StepExecution stepExecution = execution.createStepExecution(AUTO_DEBIT_REPAYMENT_STEP);
        jobRepository.add(stepExecution);
        stepExecution.setStatus(BatchStatus.STARTED);
        stepExecution.setStartTime(LocalDateTime.now());
        jobRepository.update(stepExecution);
    }

    private void finish(JobExecution execution, BatchStatus status) {
        execution.setStatus(status);
        execution.setEndTime(LocalDateTime.now());
        jobRepository.update(execution);
    }

    private List<Map<String, Object>> findJobFailures() {
        return jdbcTemplate.queryForList("SELECT batch_job_execution_id, business_date, "
                + "auto_debit_repayment_failure_point_id, loan_account_id FROM auto_debit_repayment_job_failure");
    }
}
