package com.repayment.domain.repayment.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 상환 1건의 구간별 처리 시간을 stage 태그로 나눈 Timer 하나에 기록한다. 예외로 끝나도 그 구간까지는 기록한다.
 */
@Component
public class RepaymentStageMetrics {

    static final String NAME = "repayment.stage";

    private final Map<Stage, Timer> timers = new EnumMap<>(Stage.class);

    public RepaymentStageMetrics(MeterRegistry registry) {
        for (Stage stage : Stage.values()) {
            timers.put(stage, Timer.builder(NAME)
                    .tag("stage", stage.tagValue)
                    .description("상환 구간별 처리 시간")
                    .register(registry));
        }
    }

    public <T> T record(Stage stage, Supplier<T> work) {
        return timers.get(stage).record(work);
    }

    public void record(Stage stage, Runnable work) {
        timers.get(stage).record(work);
    }

    public enum Stage {
        TX1("tx1"),
        COLLECTION("collection"),
        MARK_COLLECTED("mark_collected"),
        TX2("tx2"),
        READ_RESULT("read_result");

        private final String tagValue;

        Stage(String tagValue) {
            this.tagValue = tagValue;
        }
    }
}
