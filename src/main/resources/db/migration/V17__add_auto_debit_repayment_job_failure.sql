-- ============================================================
-- V17: 자동 이체 상환 Job 실패 기록
-- Job이 멈추면 담당자가 멈춘 실행을 찾아 원인을 해결하고 다시 실행한다.
-- 원인과 재시작 위치는 Spring Batch 메타 테이블에 있으므로, 거기에 없는 실패 지점·처리하던 대출·해결 여부만 남긴다.
-- ============================================================

CREATE TABLE auto_debit_repayment_failure_point (
    auto_debit_repayment_failure_point_id INT NOT NULL,
    name                                  VARCHAR(50) NOT NULL,
    created_at                            DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                            DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (auto_debit_repayment_failure_point_id),
    UNIQUE KEY uq_auto_debit_repayment_failure_point_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO auto_debit_repayment_failure_point (auto_debit_repayment_failure_point_id, name) VALUES
    (1, '대상 조회'),
    (2, '갚을 금액 계산'),
    (3, '상환 요청'),
    (4, '집금 결과 미확정'),
    (5, '알 수 없음');

-- 멈춘 배치 실행 1번에 1행이다. 메타 테이블은 Spring Batch가 관리하므로 batch_job_execution_id에 FK를 걸지 않는다.
-- 대상 조회에서 멈췄거나 지점을 알 수 없으면 loan_account_id는 NULL이다. resolved_at·resolution_note만 바꾸고, 행은 지우지 않는다.
CREATE TABLE auto_debit_repayment_job_failure (
    auto_debit_repayment_job_failure_id   BIGINT NOT NULL AUTO_INCREMENT,
    batch_job_execution_id                BIGINT NOT NULL,
    business_date                         DATE NOT NULL,
    auto_debit_repayment_failure_point_id INT NOT NULL,
    loan_account_id                       BIGINT NULL,
    resolved_at                           DATETIME NULL,
    resolution_note                       VARCHAR(1000) NULL,
    created_at                            DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                            DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (auto_debit_repayment_job_failure_id),
    UNIQUE KEY uq_auto_debit_repayment_job_failure_batch_job_execution_id (batch_job_execution_id),
    CONSTRAINT fk_auto_debit_repayment_job_failure_failure_point
        FOREIGN KEY (auto_debit_repayment_failure_point_id)
            REFERENCES auto_debit_repayment_failure_point (auto_debit_repayment_failure_point_id),
    CONSTRAINT fk_auto_debit_repayment_job_failure_loan_account
        FOREIGN KEY (loan_account_id) REFERENCES loan_account (loan_account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
