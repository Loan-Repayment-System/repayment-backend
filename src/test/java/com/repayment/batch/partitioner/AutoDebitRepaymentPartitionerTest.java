package com.repayment.batch.partitioner;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.item.ExecutionContext;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DisplayName("자동 이체 상환 Partitioner")
class AutoDebitRepaymentPartitionerTest {

    private final AutoDebitRepaymentPartitioner partitioner = new AutoDebitRepaymentPartitioner();

    @Test
    @DisplayName("병렬 수 3으로 나누면 partition0·1·2가 생기고 각각 파티션 번호 0·1·2와 병렬 수 3을 가진다")
    void 나머지마다_파티션을_하나씩_만든다() {
        // when
        Map<String, ExecutionContext> partitions = partitioner.partition(3);

        // then
        assertThat(partitions).containsOnlyKeys("partition0", "partition1", "partition2");
        assertThat(partitions.entrySet())
                .extracting(entry -> entry.getKey(),
                        entry -> entry.getValue().getInt(AutoDebitRepaymentPartitioner.PARTITION_INDEX),
                        entry -> entry.getValue().getInt(AutoDebitRepaymentPartitioner.PARTITION_COUNT))
                .containsExactlyInAnyOrder(
                        tuple("partition0", 0, 3),
                        tuple("partition1", 1, 3),
                        tuple("partition2", 2, 3));
    }
}
