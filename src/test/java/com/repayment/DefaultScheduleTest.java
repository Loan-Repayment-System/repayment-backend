package com.repayment;

import com.repayment.batch.scheduler.AutoDebitRepaymentScheduler;
import com.repayment.batch.scheduler.CollectionRetryScheduler;
import com.repayment.batch.scheduler.DailyClosingScheduler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("local")
@DisplayName("기본 스케줄")
class DefaultScheduleTest {

    @Autowired
    private ScheduledTaskHolder scheduledTaskHolder;

    @Test
    @DisplayName("자동 이체 상환은 0 0 9,13,16 * * *, 일마감은 0 0 0 * * *로 등록하고 집금 재요청도 등록한다")
    void 세_스케줄을_모두_등록한다() {
        // when
        Map<String, ScheduledTask> tasks = scheduledTaskHolder.getScheduledTasks().stream()
                .collect(Collectors.toMap(DefaultScheduleTest::scheduledClass, task -> task));

        // then
        assertThat(tasks).containsOnlyKeys(AutoDebitRepaymentScheduler.class.getName(),
                DailyClosingScheduler.class.getName(), CollectionRetryScheduler.class.getName());
        assertThat(cronOf(tasks.get(AutoDebitRepaymentScheduler.class.getName()))).isEqualTo("0 0 9,13,16 * * *");
        assertThat(cronOf(tasks.get(DailyClosingScheduler.class.getName()))).isEqualTo("0 0 0 * * *");
    }

    // 등록된 Runnable은 실행 결과를 추적하는 래퍼라 문자열("클래스.메서드")에서 클래스 이름을 읽는다.
    private static String scheduledClass(ScheduledTask task) {
        String method = task.getTask().getRunnable().toString();
        return method.substring(0, method.lastIndexOf('.'));
    }

    private static String cronOf(ScheduledTask task) {
        return ((CronTask) task.getTask()).getExpression();
    }
}
