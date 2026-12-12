-- ============================================================
-- 자동 이체 상환 배치 부하 테스트용 상환 DB 시드.
-- 앱이 뜬 뒤(Flyway가 테이블을 만든 뒤) 넣는다. 오늘(CURDATE()) 기준이라 넣은 날에 측정한다.
--
-- 시드는 '어제 일마감까지 끝난 상태'를 만든다. 넣은 뒤 일마감 수동 실행 API를 오늘 날짜로 1번 실행하면
-- 오늘 회차 확정, 연체 전환·연체금, 오늘 판정을 실제 로직이 만든다.
--
-- 대출 구성. 출금 대상은 대출의 1/6이다 (30만 → 5만)
--   1회 연체      대출의 5.8%     : 어제가 납입일인 회차가 납부 기한 도래로 남음 → 오늘 일마감이 연체 전환 → 출금 대상
--   납입일 5일 뒤 출금 대상 − 연체 : 이번 회차 예정 → 오늘 일마감이 확정해 납부 기한 도래 → 출금 대상
--   그 외                         : 납입일이 위 두 날이 아닌 날에 고르게. 오늘~4일 뒤 납입일 회차는 이미 출금되어 납입 완료
-- 경과 개월(지난 회차 수)은 0~12개월에 고르게 나눈다. 판정은 계약일부터 어제까지 하루 1행이다.
--
-- 상환표는 모든 대출이 같다 (원금 1천만, 고정 연 5% = 기준 3% + 가산 2%, 원리금균등 36개월).
-- 대출 n의 상환 계좌는 300-000-00000n, 대출 계좌번호는 910-000-00000n이고 펌뱅킹 시드와 맞춘다.
-- ============================================================

-- 본 측정 300000, 약식 측정 30000
SET @loan_count = 300000;

SET @today = CURDATE();
SET @overdue_day = DAY(DATE_SUB(@today, INTERVAL 1 DAY));
SET @confirm_day = DAY(DATE_ADD(@today, INTERVAL 5 DAY));
SET @overdue_count = ROUND(@loan_count * 0.058);
SET @confirm_count = ROUND(@loan_count / 6) - @overdue_count;
SET @principal = 10000000;
SET @installments = 36;

-- 납입일은 1~28일이라 어제와 5일 뒤가 모두 28일 이하인 날에만 넣을 수 있다.
DROP PROCEDURE IF EXISTS check_seed_date;
DELIMITER //
CREATE PROCEDURE check_seed_date()
BEGIN
    IF @overdue_day > 28 OR @confirm_day > 28 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '어제와 5일 뒤의 일이 모두 28일 이하인 날에 넣는다';
    END IF;
END //
DELIMITER ;
CALL check_seed_date();
DROP PROCEDURE check_seed_date;

SET SESSION cte_max_recursion_depth = 1000000;

-- ------------------------------------------------------------
-- 작업용 테이블: 모든 대출이 같은 상환표, 대출별 구성
-- ------------------------------------------------------------

DROP TABLE IF EXISTS seed_amortization;
CREATE TABLE seed_amortization (
    installment_no      INT PRIMARY KEY,
    scheduled_principal DECIMAL(23, 4) NOT NULL,
    scheduled_interest  DECIMAL(23, 4) NOT NULL,
    principal_paid_sum  DECIMAL(23, 4) NOT NULL
);

-- RepaymentAmountCalculator와 같은 식. 잔액 = 원금 − 앞 회차 원금 합, 이자 = 잔액 × 5% / 12,
-- 원금 = 원리금균등 상환액 − 이자, 마지막 회차 원금 = 남은 잔액. 원금·이자는 각각 원 미만 버린다.
INSERT INTO seed_amortization (installment_no, scheduled_principal, scheduled_interest, principal_paid_sum)
WITH RECURSIVE amortization (installment_no, balance, principal, interest) AS (
    SELECT 1,
           CAST(@principal AS DECIMAL(30, 10)),
           CAST(FLOOR(@principal * 5 / 1200 * POW(1 + 5 / 1200, @installments) / (POW(1 + 5 / 1200, @installments) - 1)
                      - @principal * 5 / 1200) AS DECIMAL(30, 10)),
           CAST(FLOOR(@principal * 5 / 1200) AS DECIMAL(30, 10))
    UNION ALL
    SELECT installment_no + 1,
           balance - principal,
           CASE
               WHEN installment_no + 1 = @installments THEN balance - principal
               ELSE FLOOR((balance - principal) * 5 / 1200 * POW(1 + 5 / 1200, @installments - installment_no)
                          / (POW(1 + 5 / 1200, @installments - installment_no) - 1)
                          - (balance - principal) * 5 / 1200)
           END,
           FLOOR((balance - principal) * 5 / 1200)
    FROM amortization
    WHERE installment_no < @installments
)
SELECT installment_no, principal, interest,
       SUM(principal) OVER (ORDER BY installment_no)
FROM amortization;

-- 대출 n의 구성. base_date는 지난 회차 다음 회차의 예정일, elapsed는 그 앞 회차 수다.
-- 그 외 대출의 납입일은 1~28일에서 어제·5일 뒤의 일을 빼고 26개 일에 고르게 나눈다.
DROP TABLE IF EXISTS seed_loan;
CREATE TABLE seed_loan (
    n               BIGINT PRIMARY KEY,
    loan_group      CHAR(1) NOT NULL,
    payment_day     INT NOT NULL,
    base_date    DATE NULL,
    elapsed         INT NOT NULL,
    contract_date   DATE NULL,
    paid_count      INT NULL,
    confirmed_count INT NULL
);

INSERT INTO seed_loan (n, loan_group, payment_day, elapsed)
WITH RECURSIVE seq (n) AS (
    SELECT 1
    UNION ALL
    SELECT n + 1 FROM seq WHERE n < @loan_count
)
SELECT n,
       CASE
           WHEN n <= @confirm_count THEN 'C'
           WHEN n <= @confirm_count + @overdue_count THEN 'O'
           ELSE 'R'
       END,
       0,
       CASE
           WHEN n <= @confirm_count + @overdue_count THEN n MOD 13
           ELSE (n DIV 26) MOD 13
       END
FROM seq;

UPDATE seed_loan SET payment_day = @confirm_day WHERE loan_group = 'C';
UPDATE seed_loan SET payment_day = @overdue_day WHERE loan_group = 'O';

-- 26개 일 중 하나를 고른 뒤, 빼야 하는 두 날을 작은 날부터 건너뛴다.
UPDATE seed_loan
SET payment_day = (n MOD 26) + 1
WHERE loan_group = 'R';
UPDATE seed_loan
SET payment_day = payment_day + 1
WHERE loan_group = 'R' AND payment_day >= LEAST(@overdue_day, @confirm_day);
UPDATE seed_loan
SET payment_day = payment_day + 1
WHERE loan_group = 'R' AND payment_day >= GREATEST(@overdue_day, @confirm_day);

-- 그 외 대출은 오늘 이후 처음 오는 납입일의 회차를 기준으로 한다.
UPDATE seed_loan
SET base_date = CASE loan_group
        WHEN 'C' THEN DATE_ADD(@today, INTERVAL 5 DAY)
        WHEN 'O' THEN DATE_SUB(@today, INTERVAL 1 DAY)
        ELSE DATE_ADD(DATE_ADD(DATE_SUB(@today, INTERVAL DAY(@today) - 1 DAY), INTERVAL payment_day - 1 DAY),
                      INTERVAL IF(payment_day < DAY(@today), 1, 0) MONTH)
    END;

-- 기준 회차가 오늘~4일 뒤면 5일 전에 확정되어 이미 출금됐다. 연체 대출은 기준 회차가 확정만 되어 있다.
UPDATE seed_loan
SET contract_date = DATE_SUB(base_date, INTERVAL elapsed + 1 MONTH),
    paid_count = elapsed + IF(loan_group = 'R' AND base_date <= DATE_ADD(@today, INTERVAL 4 DAY), 1, 0);
UPDATE seed_loan
SET confirmed_count = paid_count + IF(loan_group = 'O', 1, 0);

-- ------------------------------------------------------------
-- 상환 DB 테이블
-- ------------------------------------------------------------

INSERT INTO member (member_id, login_id, password, name) VALUES
    (1, 'loadtest', 'loadtest-password', '부하테스트');

-- 고정금리라 회차를 확정할 때 공시 기준금리를 찾지 않는다.
INSERT INTO loan_product (loan_product_id, interest_type_id, repayment_method_id, name, additional_rate) VALUES
    (1, 1, 2, '부하 테스트 고정금리 원리금균등', 2.00000);

INSERT INTO loan_contract (loan_contract_id, loan_product_id, member_id, contract_date, maturity_date,
                           contract_principal, contract_additional_rate, contract_base_rate, total_installments)
SELECT n, 1, 1, contract_date, DATE_ADD(contract_date, INTERVAL @installments MONTH),
       @principal, 2.00000, 3.00000, @installments
FROM seed_loan;

INSERT INTO loan_account (loan_account_id, loan_contract_id, repayment_bank_code, repayment_account_no, account_no,
                          loan_status_id, loan_principal_balance, monthly_payment_day, last_confirmed_installment_no)
SELECT s.n, s.n, '999',
       CONCAT('300-', LPAD(s.n DIV 1000000, 3, '0'), '-', LPAD(s.n MOD 1000000, 6, '0')),
       CONCAT('910-', LPAD(s.n DIV 1000000, 3, '0'), '-', LPAD(s.n MOD 1000000, 6, '0')),
       1, @principal - COALESCE(a.principal_paid_sum, 0), s.payment_day, s.confirmed_count
FROM seed_loan s
    LEFT JOIN seed_amortization a ON a.installment_no = s.paid_count;

-- 지난 회차는 납입 완료, 연체 대출의 기준 회차는 납부 기한 도래, 나머지는 예정·미확정이다.
-- 확정 시각은 예정일 5일 전 일마감 시각으로 둔다.
INSERT INTO repayment_schedule (loan_account_id, installment_no, repayment_schedule_status_id, scheduled_date,
                                scheduled_principal, scheduled_interest, applied_base_rate, applied_additional_rate,
                                confirmed_at, paid_principal, paid_interest)
SELECT s.n, a.installment_no,
       CASE
           WHEN a.installment_no <= s.paid_count THEN 3
           WHEN a.installment_no <= s.confirmed_count THEN 2
           ELSE 1
       END,
       DATE_ADD(s.contract_date, INTERVAL a.installment_no MONTH),
       IF(a.installment_no <= s.confirmed_count, a.scheduled_principal, NULL),
       IF(a.installment_no <= s.confirmed_count, a.scheduled_interest, NULL),
       IF(a.installment_no <= s.confirmed_count, 3.00000, NULL),
       IF(a.installment_no <= s.confirmed_count, 2.00000, NULL),
       IF(a.installment_no <= s.confirmed_count,
          TIMESTAMP(DATE_SUB(DATE_ADD(s.contract_date, INTERVAL a.installment_no MONTH), INTERVAL 5 DAY), '00:10:00'),
          NULL),
       IF(a.installment_no <= s.paid_count, a.scheduled_principal, 0),
       IF(a.installment_no <= s.paid_count, a.scheduled_interest, 0)
FROM seed_loan s
    CROSS JOIN seed_amortization a;

INSERT INTO auto_debit_agreement (loan_account_id, auto_debit_agreement_status_id, start_date, end_date)
SELECT n, 1, contract_date, NULL
FROM seed_loan;

-- 판정은 계약일부터 어제까지 하루 1행이고 모두 정상이다. 행이 많아 대출 1만 건씩 나눠 커밋한다.
DROP TABLE IF EXISTS seed_day;
CREATE TABLE seed_day (i INT PRIMARY KEY);
INSERT INTO seed_day (i)
WITH RECURSIVE seq (i) AS (
    SELECT 0
    UNION ALL
    SELECT i + 1 FROM seq WHERE i < 420
)
SELECT i FROM seq;

DROP PROCEDURE IF EXISTS insert_seed_judgments;
DELIMITER //
CREATE PROCEDURE insert_seed_judgments()
BEGIN
    DECLARE from_n BIGINT DEFAULT 1;
    WHILE from_n <= @loan_count DO
        INSERT INTO loan_status_judgment (loan_account_id, business_date, loan_judgment_status_id)
        SELECT s.n, DATE_ADD(s.contract_date, INTERVAL d.i DAY), 0
        FROM seed_loan s
            JOIN seed_day d ON d.i < DATEDIFF(@today, s.contract_date)
        WHERE s.n BETWEEN from_n AND from_n + 9999
        ORDER BY s.n, d.i;
        COMMIT;
        SET from_n = from_n + 10000;
    END WHILE;
END //
DELIMITER ;
CALL insert_seed_judgments();
DROP PROCEDURE insert_seed_judgments;

DROP TABLE seed_day;
DROP TABLE seed_loan;
DROP TABLE seed_amortization;
