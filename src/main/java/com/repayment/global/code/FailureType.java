package com.repayment.global.code;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 처리 실패 종류. 코드성 테이블 failure_type의 id와 1:1이다.
 */
@Getter
@RequiredArgsConstructor
public enum FailureType implements CodeEnum {

    BASE_RATE_FETCH_FAILED(1, "기준금리 조회 오류"),
    SCHEDULE_JUDGMENT_FAILED(2, "대출 스케줄 판정 실패"),
    LOAN_STATUS_JUDGMENT_FAILED(3, "대출 상태 판정 실패"),
    STATUS_CHANGE_PROCESSING_FAILED(4, "상태 변화 처리 실패"),
    BATCH_ABORTED(5, "배치 중단"),
    AUTO_DEBIT_JOB_LAUNCH_FAILED(6, "자동 이체 상환 Job 실행 실패"),
    AUTO_DEBIT_TARGET_READ_FAILED(7, "자동 이체 상환 대상 조회 실패"),
    REPAYABLE_AMOUNT_CALCULATION_FAILED(8, "갚을 금액 계산 실패"),
    REPAYMENT_REQUEST_FAILED(9, "상환 요청 실패"),
    COLLECTION_REJECTED(10, "집금 거절"),
    COLLECTION_RESULT_PENDING(11, "집금 결과 미확정"),
    REPAYMENT_REFLECTION_FAILED(12, "상환 반영 실패");

    private final int id;
    private final String description;
}
