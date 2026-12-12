# ERD

스키마의 정본은 `src/main/resources/db/migration/`의 Flyway 마이그레이션이다.
컬럼 상세는 [table_definition.md](./reference/table_definition.md)를 참고한다.

## 테이블 목록

| 구분 | 테이블 | 한글명 |
|---|---|---|
| 회원 | `member` | 회원 |
| 상품·대출 | `loan_product` | 대출상품 |
| | `loan_contract` | 대출계약 |
| | `loan_account` | 대출계좌 |
| | `repayment_schedule` | 상환 스케줄(회차) |
| | `base_rate_history` | 기준금리(KORIBOR 12개월) 이력 |
| 판정·연체 | `loan_status_judgment` | 대출 상태 판정 |
| | `installment_delinquency_charge` | 회차 연체금 (판정 11·21) |
| | `loan_acceleration` | 기한이익상실 (판정 12·13·22·23) |
| | `acceleration_daily_charge` | 기한이익상실 하루 기록 |
| | `loan_maturity_overdue` | 만기 경과 (판정 1) |
| | `maturity_overdue_daily_charge` | 만기 경과 하루 기록 |
| 납부 | `repayment` | 상환 1건 |
| | `repayment_allocation` | 충당 상세 (상환 1건이 대상 하나에 충당한 금액) |
| 일마감 | `daily_closing` | 일마감 실행 기록 |
| 자동 이체 상환 | `auto_debit_repayment_job_failure` | 자동 이체 상환 Job 실패 |
| | `auto_debit_repayment_skipped_loan` | 자동 이체 상환에서 건너뛴 대출 |

코드성 테이블 11개: `interest_type`, `repayment_method`, `loan_status`, `repayment_schedule_status`,
`loan_judgment_status`, `delinquency_status`, `repayment_channel`, `daily_closing_status`, `repayment_target_type`, `auto_debit_repayment_failure_reason`,
`auto_debit_repayment_skip_reason`

- 코드성 테이블의 id는 enum과 1:1로 대응한다. 초기 데이터는 `V1__code_table_data.sql`에 있고, `repayment_target_type`은 `V8__merge_repayment_allocation.sql`, `auto_debit_repayment_failure_reason`은 `V19__replace_auto_debit_repayment_failure_point_with_reason.sql`, `auto_debit_repayment_skip_reason`은 `V20__add_auto_debit_repayment_skipped_loan.sql`에 있다.
- `loan_judgment_status`의 id는 판정 번호와 같다. 십의 자리는 상환 방법(1 만기일시, 2 분할상환), 일의 자리는 단계(1 회차 연체, 2 기한이익상실, 3 기한이익상실 ❻항)이고, 한 자리는 상환 방법과 상관없는 상태다(0 정상, 1 만기 경과 미상환, 2 완제).
- Spring Batch 메타 테이블(`BATCH_*` 9개)은 `V2__spring_batch_schema.sql`이 만든다.

## 관계

```mermaid
erDiagram
    member ||--o{ loan_contract : "체결"
    loan_product ||--o{ loan_contract : ""
    loan_contract ||--|| loan_account : "개설"
    loan_account ||--o{ repayment_schedule : ""
    loan_account ||--o{ loan_status_judgment : "상태 판정"
    repayment_schedule ||--o{ installment_delinquency_charge : ""
    loan_account ||--o| loan_acceleration : "기한이익상실"
    loan_acceleration ||--o{ acceleration_daily_charge : ""
    loan_account ||--o| loan_maturity_overdue : "만기 경과"
    loan_maturity_overdue ||--o{ maturity_overdue_daily_charge : ""
    loan_account ||--o{ repayment : "납부"
    repayment ||--o{ repayment_allocation : "충당"
    loan_account ||--o{ auto_debit_repayment_skipped_loan : "자동 이체 상환 건너뜀"
```

- 관계선이 없는 테이블: `base_rate_history`, `daily_closing`, `auto_debit_repayment_job_failure`
- 계좌와 이체는 펌뱅킹 서버가 맡는다. `loan_account`는 상환 계좌를 은행코드와 계좌번호 값으로 가진다.
- `repayment_allocation.target_id`는 대상 종류마다 가리키는 테이블이 달라 관계선을 긋지 않았다(FK 없음).
- 코드성 테이블과의 관계는 생략했다.
