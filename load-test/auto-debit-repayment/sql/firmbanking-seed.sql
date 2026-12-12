-- ============================================================
-- 자동 이체 상환 배치 부하 테스트용 펌뱅킹 DB 고객 계좌와 캐피탈 출금 동의.
-- 펌뱅킹이 뜬 뒤(Flyway가 테이블을 만든 뒤) 넣는다. 상환 DB 시드(seed.sql)의 대출 n과 짝이다.
--   고객 계좌 = 대출 n의 상환 계좌 300-000-00000n
--   납부자번호 = 대출 n의 계좌번호 910-000-00000n
-- 잔액은 출금이 잔액 부족으로 거절되지 않게 넉넉히 둔다.
-- ============================================================

-- 상환 DB 시드의 @loan_count와 같게 둔다. 본 측정 300000, 약식 측정 30000
SET @account_count = 300000;

SET SESSION cte_max_recursion_depth = 1000000;

INSERT INTO account (bank_code, account_no, holder_name, holder_birth_date, balance)
WITH RECURSIVE seq (n) AS (
    SELECT 1
    UNION ALL
    SELECT n + 1 FROM seq WHERE n < @account_count
)
SELECT '999', CONCAT('300-', LPAD(n DIV 1000000, 3, '0'), '-', LPAD(n MOD 1000000, 6, '0')),
       '부하테스트', '900101', 100000000
FROM seq;

INSERT INTO withdrawal_consent (company_no, account_id, consent_status_id, payer_no, applied_date)
SELECT 'CAPITAL00001', account_id, 1, CONCAT('910-', SUBSTRING(account_no, 5)), DATE_FORMAT(CURDATE(), '%Y%m%d')
FROM account
WHERE bank_code = '999'
  AND account_no LIKE '300-%';
