package com.repayment.global.code;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 자동 이체 상환 Job이 멈춘 이유. 코드성 테이블 auto_debit_repayment_failure_reason의 id와 1:1이다.
 */
@Getter
@RequiredArgsConstructor
public enum AutoDebitRepaymentFailureReason implements CodeEnum {

    TARGET_READ_FAILED(1, "대상 대출 조회 실패"),
    REPAYABLE_AMOUNT_DB_ERROR(2, "갚을 금액 계산 중 DB 오류"),
    CODE_DATA_MISMATCH(3, "코드와 DB 불일치"),
    DATA_INCONSISTENCY_LIMIT_EXCEEDED(4, "대출 데이터 불일치 초과"),
    COLLECTION_REQUEST_SAVE_FAILED(5, "집금 요청 저장 실패"),
    FIRMBANKING_NOT_RESPONDING(6, "펌뱅킹 응답 없음"),
    PROCESS_STOPPED(7, "배치 프로세스 멈춤"),
    UNKNOWN(8, "알 수 없음");

    private final int id;
    private final String description;
}
