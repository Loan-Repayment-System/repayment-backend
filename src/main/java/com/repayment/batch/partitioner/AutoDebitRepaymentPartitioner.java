package com.repayment.batch.partitioner;

import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 자동 이체 상환 대상을 대출 ID를 병렬 수로 나눈 나머지로 파티션에 나눈다. 파티션 K는 나머지가 K인 대출만 읽는다.
 * 대출이 어떤 순서로 쌓였든 파티션마다 대상 수가 고르게 나뉜다.
 */
@Component
public class AutoDebitRepaymentPartitioner implements Partitioner {

    public static final String PARTITION_INDEX = "partitionIndex";
    public static final String PARTITION_COUNT = "partitionCount";

    @Override
    public Map<String, ExecutionContext> partition(int gridSize) {
        Map<String, ExecutionContext> partitions = new HashMap<>();
        for (int index = 0; index < gridSize; index++) {
            ExecutionContext context = new ExecutionContext();
            context.putInt(PARTITION_INDEX, index);
            context.putInt(PARTITION_COUNT, gridSize);
            partitions.put("partition" + index, context);
        }
        return partitions;
    }
}
