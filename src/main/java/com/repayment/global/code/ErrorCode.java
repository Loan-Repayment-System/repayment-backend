package com.repayment.global.code;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * 실패 응답의 code·message·상태코드를 관리한다.
 * 응답의 code는 상수 이름을 그대로 쓴다.
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // 공통
    INVALID_INPUT_VALUE(HttpStatus.BAD_REQUEST, "입력값이 올바르지 않습니다."),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 경로를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청 방식입니다."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내부 오류가 발생했습니다."),

    // 일마감
    PREVIOUS_DAILY_CLOSING_NOT_COMPLETED(HttpStatus.INTERNAL_SERVER_ERROR, "전날 일마감이 완료되지 않았습니다."),
    DAILY_CLOSING_ALREADY_COMPLETED(HttpStatus.INTERNAL_SERVER_ERROR, "이미 완료된 일마감입니다."),
    DAILY_CLOSING_ALREADY_RUNNING(HttpStatus.INTERNAL_SERVER_ERROR, "같은 기준일의 일마감이 이미 진행중입니다."),
    DAILY_CLOSING_NOT_RUNNING(HttpStatus.INTERNAL_SERVER_ERROR, "진행중인 일마감이 없습니다."),
    DAILY_CLOSING_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "일마감을 완료하지 못했습니다."),

    // 기준금리
    BASE_RATE_FETCH_FAILED(HttpStatus.BAD_GATEWAY, "기준금리를 조회하지 못했습니다."),
    BASE_RATE_NOT_FOUND(HttpStatus.INTERNAL_SERVER_ERROR, "적용할 기준금리를 찾지 못했습니다."),

    // 대출
    LOAN_ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "대출을 찾을 수 없습니다."),
    LOAN_STATUS_JUDGMENT_NOT_FOUND(HttpStatus.INTERNAL_SERVER_ERROR, "기준일의 대출 상태 판정을 찾지 못했습니다."),
    LOAN_ALREADY_PAID_OFF(HttpStatus.UNPROCESSABLE_ENTITY, "이미 완제된 대출입니다."),
    INVALID_CONTRACT_PRINCIPAL(HttpStatus.BAD_REQUEST, "약정금액은 1원 이상 원 단위로 입력해 주세요."),
    INVALID_TOTAL_INSTALLMENTS(HttpStatus.BAD_REQUEST, "회차 수는 1 이상으로 입력해 주세요."),

    // 대출 상품
    LOAN_PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "대출 상품을 찾을 수 없습니다."),

    // 대출 스케줄
    REPAYMENT_SCHEDULE_NOT_FOUND(HttpStatus.INTERNAL_SERVER_ERROR, "상환 회차를 찾지 못했습니다."),
    REPAYMENT_SCHEDULE_NOT_CONFIRMABLE(HttpStatus.INTERNAL_SERVER_ERROR, "확정할 수 없는 상태의 회차입니다."),
    INVALID_CONFIRM_DATE(HttpStatus.INTERNAL_SERVER_ERROR, "확정할 수 있는 기간이 아닙니다."),
    INVALID_INSTALLMENT_CONFIRM_ORDER(HttpStatus.INTERNAL_SERVER_ERROR, "앞 회차를 먼저 확정해야 합니다."),
    UNCONFIRMED_INSTALLMENT_PAST_DUE(HttpStatus.INTERNAL_SERVER_ERROR, "예정일이 지났는데 금액이 확정되지 않은 회차입니다."),

    // 연체금
    INSTALLMENT_DELINQUENCY_NOT_APPLICABLE(HttpStatus.INTERNAL_SERVER_ERROR, "회차 연체금을 쌓을 수 없는 판정입니다."),

    // 기한이익상실
    LOAN_ACCELERATION_NOT_FOUND(HttpStatus.INTERNAL_SERVER_ERROR, "기한이익상실 전환 기록을 찾지 못했습니다."),
    ACCELERATION_DELINQUENCY_NOT_APPLICABLE(HttpStatus.INTERNAL_SERVER_ERROR, "기한이익상실 연체금을 쌓을 수 없는 판정입니다."),

    // 만기 경과
    LOAN_MATURITY_OVERDUE_NOT_FOUND(HttpStatus.INTERNAL_SERVER_ERROR, "만기 경과 전환 기록을 찾지 못했습니다."),

    // 상환
    INVALID_REPAYMENT_AMOUNT(HttpStatus.BAD_REQUEST, "상환 금액은 1원 이상 원 단위로 입력해 주세요."),
    NOTHING_TO_REPAY(HttpStatus.UNPROCESSABLE_ENTITY, "지금 갚을 금액이 없습니다."),
    REPAYMENT_EXCEEDS_REPAYABLE_AMOUNT(HttpStatus.UNPROCESSABLE_ENTITY, "상환 금액이 갚을 금액보다 많습니다."),
    REPAYMENT_TARGET_TYPE_MISMATCH(HttpStatus.INTERNAL_SERVER_ERROR, "충당할 수 없는 종류의 대상이 있습니다."),
    REPAYMENT_AMOUNT_LEFT_OVER(HttpStatus.INTERNAL_SERVER_ERROR, "충당하고 남은 금액이 있습니다."),
    REPAYMENT_UNAVAILABLE_DURING_CLOSING(HttpStatus.SERVICE_UNAVAILABLE, "일마감 처리 중이라 지금은 상환할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    INSUFFICIENT_BALANCE(HttpStatus.UNPROCESSABLE_ENTITY, "상환 계좌의 잔액이 부족합니다."),
    WITHDRAWAL_CONSENT_NOT_REGISTERED(HttpStatus.UNPROCESSABLE_ENTITY, "상환 계좌의 출금 동의가 등록되어 있지 않습니다."),
    WITHDRAWAL_ACCOUNT_NOT_FOUND(HttpStatus.UNPROCESSABLE_ENTITY, "상환 계좌를 찾을 수 없습니다."),
    COLLECTION_FAILED(HttpStatus.BAD_GATEWAY, "상환금 출금에 실패했습니다. 잠시 후 다시 시도해 주세요."),
    COLLECTION_RESULT_PENDING(HttpStatus.ACCEPTED, "상환금 출금 결과를 확인하고 있습니다. 다시 상환하지 말고 잠시 후 상환 내역을 확인해 주세요."),
    REPAYMENT_REFLECTION_PENDING(HttpStatus.ACCEPTED, "상환금은 출금되었고 상환을 반영하고 있습니다. 잠시 후 상환 내역을 확인해 주세요."),
    REPAYMENT_IN_PROGRESS(HttpStatus.CONFLICT, "처리 중인 상환이 있습니다. 잠시 후 상환 내역을 확인해 주세요."),
    COLLECTION_REQUEST_NOT_COLLECTED(HttpStatus.INTERNAL_SERVER_ERROR, "집금 완료 상태가 아닌 집금 요청입니다."),
    AUTO_DEBIT_REPAYMENT_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "자동 이체 상환을 완료하지 못했습니다."),
    AUTO_DEBIT_REPAYMENT_ABORTED(HttpStatus.INTERNAL_SERVER_ERROR, "DB 장애나 펌뱅킹 응답 없음으로 자동 이체 상환을 중단했습니다."),
    AUTO_DEBIT_REPAYMENT_EXECUTION_NOT_FOUND(HttpStatus.NOT_FOUND, "재시작할 자동 이체 상환 실행을 찾지 못했습니다."),
    AUTO_DEBIT_REPAYMENT_ALREADY_COMPLETED(HttpStatus.CONFLICT, "이미 완료된 자동 이체 상환 실행이라 재시작할 수 없습니다."),
    AUTO_DEBIT_REPAYMENT_ALREADY_RUNNING(HttpStatus.CONFLICT, "자동 이체 상환이 아직 실행 중이라 재시작할 수 없습니다."),
    AUTO_DEBIT_REPAYMENT_PAST_BUSINESS_DATE(HttpStatus.UNPROCESSABLE_ENTITY, "기준일이 지난 자동 이체 상환 실행은 재시작할 수 없습니다."),
    AUTO_DEBIT_REPAYMENT_JOB_FAILURE_NOT_FOUND(HttpStatus.NOT_FOUND, "자동 이체 상환 Job 실패 기록을 찾지 못했습니다."),
    AUTO_DEBIT_REPAYMENT_JOB_FAILURE_ALREADY_RESOLVED(HttpStatus.CONFLICT, "이미 해결된 자동 이체 상환 Job 실패 기록입니다."),
    ;

    private final HttpStatus status;
    private final String message;

    public String getCode() {
        return name();
    }
}
