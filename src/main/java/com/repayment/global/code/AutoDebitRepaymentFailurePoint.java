package com.repayment.global.code;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 자동 이체 상환 Job이 멈춘 지점. 코드성 테이블 auto_debit_repayment_failure_point의 id와 1:1이다.
 */
@Getter
@RequiredArgsConstructor
public enum AutoDebitRepaymentFailurePoint implements CodeEnum {

    TARGET_READ(1, "대상 조회"),
    REPAYABLE_AMOUNT_CALCULATION(2, "갚을 금액 계산"),
    REPAYMENT_REQUEST(3, "상환 요청"),
    COLLECTION_RESULT_PENDING(4, "집금 결과 미확정"),
    UNKNOWN(5, "알 수 없음");

    private final int id;
    private final String description;
}
