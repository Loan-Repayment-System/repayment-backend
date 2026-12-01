package com.repayment.global.code;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 처리 실패의 결과. 코드성 테이블 failure_result의 id와 1:1이다.
 */
@Getter
@RequiredArgsConstructor
public enum FailureResult implements CodeEnum {

    JOB_FAILED(1, "Job 실패"),
    ITEM_SKIPPED(2, "그 건만 건너뜀"),
    RETRY_STOPPED(3, "재처리 중단");

    private final int id;
    private final String description;
}
