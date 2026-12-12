package com.repayment.global.code;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 자동 이체 상환에서 대출을 건너뛴 이유. 코드성 테이블 auto_debit_repayment_skip_reason의 id와 1:1이다.
 */
@Getter
@RequiredArgsConstructor
public enum AutoDebitRepaymentSkipReason implements CodeEnum {

    LOAN_DATA_INCONSISTENCY(1, "대출 데이터 불일치"),
    COLLECTION_FAILED(2, "집금 거절"),
    UNKNOWN(3, "알 수 없음");

    private final int id;
    private final String description;
}
