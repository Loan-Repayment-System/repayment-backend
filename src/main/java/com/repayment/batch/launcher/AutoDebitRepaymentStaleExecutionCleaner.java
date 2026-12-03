package com.repayment.batch.launcher;

import com.repayment.domain.repayment.mapper.AutoDebitRepaymentJobFailureMapper;
import com.repayment.global.code.AutoDebitRepaymentFailurePoint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 앱이 뜰 때 실행 중으로 남은 자동 이체 상환 실행을 실패로 바꾼다.
 * 프로세스가 죽으면 실행이 STARTED로 남아 재시작이 거부되고, 리스너가 돌지 못해 Job 실패 기록도 없다.
 * 서버는 한 대라 앱이 뜨는 시점에 실행 중인 실행은 모두 죽은 실행이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutoDebitRepaymentStaleExecutionCleaner {

    private final JobExplorer jobExplorer;
    private final JobRepository jobRepository;
    private final Job autoDebitRepaymentJob;
    private final AutoDebitRepaymentJobFailureMapper autoDebitRepaymentJobFailureMapper;
    private final Clock clock;

    // 정리하지 못해도 앱 기동은 막지 않고, 담당자가 찾을 수 있게 에러 로그를 남긴다.
    @EventListener(ApplicationReadyEvent.class)
    public void cleanUp() {
        for (JobExecution execution : jobExplorer.findRunningJobExecutions(autoDebitRepaymentJob.getName())) {
            try {
                fail(execution);
            } catch (RuntimeException e) {
                log.error("실행 중으로 남은 자동 이체 상환 실행 정리 실패 jobExecutionId={}", execution.getId(), e);
            }
        }
    }

    // 어느 대출에서 멈췄는지 모르므로 실패 지점은 알 수 없음, 대출은 비운다.
    private void fail(JobExecution execution) {
        LocalDateTime now = LocalDateTime.now(clock);
        for (StepExecution stepExecution : execution.getStepExecutions()) {
            if (stepExecution.getStatus().isRunning()) {
                stepExecution.setStatus(BatchStatus.FAILED);
                stepExecution.setExitStatus(ExitStatus.FAILED);
                stepExecution.setEndTime(now);
                jobRepository.update(stepExecution);
            }
        }
        execution.setStatus(BatchStatus.FAILED);
        execution.setExitStatus(ExitStatus.FAILED);
        execution.setEndTime(now);
        jobRepository.update(execution);

        LocalDate businessDate = execution.getJobParameters().getLocalDate("businessDate");
        autoDebitRepaymentJobFailureMapper.insertJobFailure(execution.getId(), businessDate,
                AutoDebitRepaymentFailurePoint.UNKNOWN, null);
        log.warn("실행 중으로 남은 자동 이체 상환 실행을 실패로 바꿈 jobExecutionId={} businessDate={}",
                execution.getId(), businessDate);
    }
}
