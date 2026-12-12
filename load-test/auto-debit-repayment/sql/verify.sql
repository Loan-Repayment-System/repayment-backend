-- ============================================================
-- 자동 이체 상환 배치 부하 테스트 정합성 확인. 자동 이체 상환 Job이 끝난 뒤 상환 DB에서 실행한다.
-- 측정마다 DB를 시드 직후로 되돌리므로 테이블 전체가 이번 실행분이다.
-- ============================================================

-- 1. 집금 요청 상태별 건수. 요청(1)·집금 완료(2)가 0건이어야 한다.
SELECT s.name AS status, COUNT(cr.collection_request_id) AS count
FROM collection_request_status s
    LEFT JOIN collection_request cr ON cr.collection_request_status_id = s.collection_request_status_id
GROUP BY s.collection_request_status_id, s.name
ORDER BY s.collection_request_status_id;

-- 2. 상환 완료 요청과 상환의 건수·금액이 같아야 한다.
-- 3. 상환의 건수·금액은 펌뱅킹 정합성 SQL의 이체 성공 건수·금액과 같아야 한다.
SELECT 'collection_request(상환 완료)' AS source, COUNT(*) AS count, COALESCE(SUM(amount), 0) AS amount
FROM collection_request
WHERE collection_request_status_id = 3
UNION ALL
SELECT 'repayment', COUNT(*), COALESCE(SUM(paid_amount), 0)
FROM repayment;

-- 4. 대출마다 상환은 1건 이하여야 한다. 0행이어야 한다.
SELECT loan_account_id, COUNT(*) AS repayment_count
FROM repayment
GROUP BY loan_account_id
HAVING COUNT(*) > 1;

-- 5. 상환 건수와 출금 대상 수가 같아야 한다. 출금 대상 수는 마지막 자동 이체 상환 Step의 write 건수다.
SELECT (SELECT COUNT(*) FROM repayment) AS repayment_count,
       (SELECT write_count
        FROM BATCH_STEP_EXECUTION
        WHERE step_name = 'autoDebitRepaymentStep'
        ORDER BY step_execution_id DESC
        LIMIT 1) AS target_count;

-- 6. 건너뛴 대출 기록이 0건이어야 한다.
SELECT COUNT(*) AS skipped_count
FROM auto_debit_repayment_skipped_loan;
