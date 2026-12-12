-- ============================================================
-- V19: 자동 이체 상환 Job 실패 기록의 실패 지점을 실패 이유로 교체
-- 실패 지점은 같은 단계에서 다른 이유로 멈추면 구분하지 못하므로, 멈춘 이유를 남긴다.
-- ============================================================

CREATE TABLE auto_debit_repayment_failure_reason (
    auto_debit_repayment_failure_reason_id INT NOT NULL,
    name                                   VARCHAR(50) NOT NULL,
    created_at                             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (auto_debit_repayment_failure_reason_id),
    UNIQUE KEY uq_auto_debit_repayment_failure_reason_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO auto_debit_repayment_failure_reason (auto_debit_repayment_failure_reason_id, name) VALUES
    (1, '대상 대출 조회 실패'),
    (2, '갚을 금액 계산 중 DB 오류'),
    (3, '코드와 DB 불일치'),
    (4, '대출 데이터 불일치 초과'),
    (5, '집금 요청 저장 실패'),
    (6, '펌뱅킹 응답 없음'),
    (7, '배치 프로세스 멈춤'),
    (8, '알 수 없음');

ALTER TABLE auto_debit_repayment_job_failure
    ADD COLUMN auto_debit_repayment_failure_reason_id INT NOT NULL AFTER business_date,
    ADD CONSTRAINT fk_auto_debit_repayment_job_failure_failure_reason
        FOREIGN KEY (auto_debit_repayment_failure_reason_id)
            REFERENCES auto_debit_repayment_failure_reason (auto_debit_repayment_failure_reason_id);

ALTER TABLE auto_debit_repayment_job_failure
    DROP FOREIGN KEY fk_auto_debit_repayment_job_failure_failure_point;

ALTER TABLE auto_debit_repayment_job_failure
    DROP COLUMN auto_debit_repayment_failure_point_id;

DROP TABLE auto_debit_repayment_failure_point;
