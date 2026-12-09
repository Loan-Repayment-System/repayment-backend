-- ============================================================
-- V18: 자동 이체 상환 Job 실패 기록에서 처리하던 대출 삭제
-- Job을 멈추는 실패는 DB·펌뱅킹 같은 공통 원인에서 생기므로, 처리하던 대출은 원인을 찾는 데 도움이 되지 않는다.
-- ============================================================

ALTER TABLE auto_debit_repayment_job_failure
    DROP FOREIGN KEY fk_auto_debit_repayment_job_failure_loan_account;

ALTER TABLE auto_debit_repayment_job_failure
    DROP COLUMN loan_account_id;
