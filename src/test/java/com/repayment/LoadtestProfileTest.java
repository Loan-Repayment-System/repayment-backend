package com.repayment;

import com.repayment.batch.scheduler.CollectionRetryScheduler;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfig.class)
@ActiveProfiles("loadtest")
// 테스트는 기본으로 Prometheus 내보내기를 끄므로 다시 켠다.
@AutoConfigureObservability(tracing = false)
@DisplayName("loadtest 프로필")
class LoadtestProfileTest {

    @Autowired
    private ScheduledTaskHolder scheduledTaskHolder;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    @DisplayName("등록된 스케줄은 집금 재요청뿐이고 자동 이체 상환·일마감은 없다")
    void 집금_재요청_스케줄만_등록한다() {
        // when
        List<String> scheduledClasses = scheduledTaskHolder.getScheduledTasks().stream()
                .map(LoadtestProfileTest::scheduledClass)
                .toList();

        // then
        assertThat(scheduledClasses).containsExactly(CollectionRetryScheduler.class.getName());
    }

    @Test
    @DisplayName("Prometheus 지표에 repayment.stage·spring.batch.item.read·spring.batch.item.process·spring.batch.chunk.write의 히스토그램 버킷이 있다")
    void 지점별_Timer의_히스토그램_버킷을_낸다() {
        // given
        // Spring Batch Timer는 Job이 실행될 때 등록되므로 같은 이름으로 미리 등록한다.
        Timer.builder("spring.batch.item.read").register(meterRegistry);
        Timer.builder("spring.batch.item.process").register(meterRegistry);
        Timer.builder("spring.batch.chunk.write").register(meterRegistry);

        // when
        String body = restTemplate.getForObject("/actuator/prometheus", String.class);

        // then
        assertThat(body).contains(
                "repayment_stage_seconds_bucket",
                "spring_batch_item_read_seconds_bucket",
                "spring_batch_item_process_seconds_bucket",
                "spring_batch_chunk_write_seconds_bucket");
    }

    // 등록된 Runnable은 실행 결과를 추적하는 래퍼라 문자열("클래스.메서드")에서 클래스 이름을 읽는다.
    private static String scheduledClass(ScheduledTask task) {
        String method = task.getTask().getRunnable().toString();
        return method.substring(0, method.lastIndexOf('.'));
    }
}
