-- ============================================================
-- V20: 자동 이체 상환에서 건너뛴 대출 기록
-- 대출 1건만 건너뛰고 Job은 계속하는 실패 중 담당자가 확인할 것만 남긴다.
-- 건너뛴 대출은 원인을 고치면 다음 실행에서 상환되므로 해결 여부는 남기지 않는다.
-- ============================================================

CREATE TABLE auto_debit_repayment_skip_reason (
    auto_debit_repayment_skip_reason_id INT NOT NULL,
    name                                VARCHAR(50) NOT NULL,
    created_at                          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (auto_debit_repayment_skip_reason_id),
    UNIQUE KEY uq_auto_debit_repayment_skip_reason_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO auto_debit_repayment_skip_reason (auto_debit_repayment_skip_reason_id, name) VALUES
    (1, '대출 데이터 불일치'),
    (2, '집금 거절'),
    (3, '알 수 없음');

-- 건너뛴 대출 1건에 1행이다. 메타 테이블은 Spring Batch가 관리하므로 batch_job_execution_id에 FK를 걸지 않는다.
-- 행은 고치거나 지우지 않는다.
CREATE TABLE auto_debit_repayment_skipped_loan (
    auto_debit_repayment_skipped_loan_id BIGINT NOT NULL AUTO_INCREMENT,
    batch_job_execution_id               BIGINT NOT NULL,
    business_date                        DATE NOT NULL,
    loan_account_id                      BIGINT NOT NULL,
    auto_debit_repayment_skip_reason_id  INT NOT NULL,
    created_at                           DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                           DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (auto_debit_repayment_skipped_loan_id),
    CONSTRAINT fk_auto_debit_repayment_skipped_loan_loan_account
        FOREIGN KEY (loan_account_id) REFERENCES loan_account (loan_account_id),
    CONSTRAINT fk_auto_debit_repayment_skipped_loan_skip_reason
        FOREIGN KEY (auto_debit_repayment_skip_reason_id)
            REFERENCES auto_debit_repayment_skip_reason (auto_debit_repayment_skip_reason_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
