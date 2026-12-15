package com.repayment.batch.launcher;

import com.repayment.batch.job.AutoDebitRepaymentJobConfig;
import com.repayment.domain.repayment.dto.response.AutoDebitRepaymentRunResponse;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAlreadyCompletedException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentAlreadyRunningException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentExecutionNotFoundException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentFailedException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentPastBusinessDateException;
import com.repayment.domain.repayment.mapper.AutoDebitRepaymentJobFailureMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionException;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.repository.JobInstanceAlreadyCompleteException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 오늘(Asia/Seoul)을 기준일로 자동 이체 상환 Job을 실행한다. 스케줄 실행과 수동 실행이 같은 Job 파라미터로 실행하도록 한곳에 둔다.
 * Job은 끝날 때까지 기다린다. Step이 실패해도 JobLauncher는 예외 대신 '실패' 상태의 실행 결과를 돌려준다.
 * 재시작은 실패한 JobExecution과 같은 Job 파라미터로 실행해, 같은 JobInstance의 새 JobExecution이 멈춘 지점부터 이어 가게 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutoDebitRepaymentJobRunner {

    private final JobLauncher jobLauncher;
    private final Job autoDebitRepaymentJob;
    private final JobExplorer jobExplorer;
    private final AutoDebitRepaymentJobFailureMapper autoDebitRepaymentJobFailureMapper;
    private final Clock clock;

    /**
     * 스케줄 실행용. 실행 결과를 그대로 돌려준다.
     */
    public JobExecution run() throws JobExecutionException {
        return launch(LocalDateTime.now(clock));
    }

    /**
     * 수동 실행용. 완료되지 않았으면 실패 원인을 담은 예외를 던져 실패 응답이 되게 한다.
     */
    public AutoDebitRepaymentRunResponse runManually() {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate businessDate = now.toLocalDate();
        JobExecution execution;
        try {
            execution = launch(now);
        } catch (JobExecutionException e) {
            throw new AutoDebitRepaymentFailedException(businessDate, e);
        }
        return toResponse(businessDate, execution);
    }

    /**
     * 수동 재시작용. 완료되면 같은 JobInstance의 Job 실패 기록을 모두 해결 표시한다.
     * 기준일이 오늘인 실행만 재시작한다. Reader는 기준일로, 상환은 오늘로 계산해 지난 기준일이면 두 날짜가 어긋난다.
     * JobOperator.restart는 Job을 JobRegistry에 따로 등록해야 해서, 같은 일을 하는 JobLauncher.run을 쓴다.
     */
    public AutoDebitRepaymentRunResponse restartManually(Long jobExecutionId) {
        JobExecution failed = jobExplorer.getJobExecution(jobExecutionId);
        if (failed == null || !failed.getJobInstance().getJobName().equals(autoDebitRepaymentJob.getName())) {
            throw new AutoDebitRepaymentExecutionNotFoundException(jobExecutionId);
        }
        JobParameters parameters = failed.getJobParameters();
        LocalDate businessDate = parameters.getLocalDate("businessDate");
        if (!businessDate.equals(LocalDate.now(clock))) {
            throw new AutoDebitRepaymentPastBusinessDateException(jobExecutionId, businessDate);
        }
        JobExecution execution;
        try {
            execution = jobLauncher.run(autoDebitRepaymentJob, parameters);
        } catch (JobInstanceAlreadyCompleteException e) {
            throw new AutoDebitRepaymentAlreadyCompletedException(jobExecutionId, e);
        } catch (JobExecutionAlreadyRunningException e) {
            throw new AutoDebitRepaymentAlreadyRunningException(jobExecutionId, e);
        } catch (JobExecutionException e) {
            throw new AutoDebitRepaymentFailedException(businessDate, e);
        }
        AutoDebitRepaymentRunResponse response = toResponse(businessDate, execution);
        resolveJobFailures(execution);
        return response;
    }

    private AutoDebitRepaymentRunResponse toResponse(LocalDate businessDate, JobExecution execution) {
        if (execution.getStatus() != BatchStatus.COMPLETED) {
            List<Throwable> failures = execution.getAllFailureExceptions();
            throw new AutoDebitRepaymentFailedException(businessDate, failures.isEmpty() ? null : failures.get(0));
        }
        // 관리 Step이 파티션들의 건수를 합쳐 갖고 있다. 파티션의 StepExecution까지 더하면 두 번 세어진다.
        List<StepExecution> managerSteps = execution.getStepExecutions().stream()
                .filter(step -> step.getStepName().equals(AutoDebitRepaymentJobConfig.STEP_NAME))
                .toList();
        return AutoDebitRepaymentRunResponse.builder()
                .businessDate(businessDate)
                .readCount(managerSteps.stream().mapToLong(StepExecution::getReadCount).sum())
                .attemptedCount(managerSteps.stream().mapToLong(StepExecution::getWriteCount).sum())
                .build();
    }

    // 재시작은 이미 완료됐으므로, 해결 표시에 실패해도 실패 응답으로 바꾸지 않고 담당자가 찾을 수 있게 에러 로그를 남긴다.
    private void resolveJobFailures(JobExecution completed) {
        List<Long> jobExecutionIds = jobExplorer.getJobExecutions(completed.getJobInstance()).stream()
                .map(JobExecution::getId)
                .toList();
        try {
            autoDebitRepaymentJobFailureMapper.updateResolvedByBatchJobExecutionIds(jobExecutionIds,
                    LocalDateTime.now(clock), "재시작 완료 jobExecutionId=" + completed.getId());
        } catch (RuntimeException e) {
            log.error("자동 이체 상환 Job 실패 기록 해결 표시 실패 jobExecutionIds={}", jobExecutionIds, e);
        }
    }

    private JobExecution launch(LocalDateTime now) throws JobExecutionException {
        JobParameters parameters = new JobParametersBuilder()
                .addLocalDate("businessDate", now.toLocalDate())
                .addLocalDateTime("requestedAt", now)
                .toJobParameters();
        return jobLauncher.run(autoDebitRepaymentJob, parameters);
    }
}
