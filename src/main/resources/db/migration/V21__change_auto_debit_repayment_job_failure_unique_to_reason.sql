-- ============================================================
-- V21: 자동 이체 상환 Job 실패를 실행·실패 이유마다 1행으로 바꾼다
-- 파티셔닝하면 한 실행에서 여러 파티션이 실패한다. 같은 원인은 1행만 남기고, 원인이 다르면 모두 남긴다.
-- ============================================================

ALTER TABLE auto_debit_repayment_job_failure
    ADD UNIQUE KEY uq_auto_debit_repayment_job_failure_execution_reason
        (batch_job_execution_id, auto_debit_repayment_failure_reason_id),
    DROP INDEX uq_auto_debit_repayment_job_failure_batch_job_execution_id;
