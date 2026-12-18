# repayment-backend

가계대출 상품설명서를 바탕으로 한 대출금 상환 시스템의 백엔드 서버입니다.

> 현재 README는 임시 요약본입니다.

## 구현된 기능

| 구분 | 기능 | API |
|---|---|---|
| 온라인 | 대출 조회 | `GET /api/loans/{loanAccountId}` |
| 온라인 | 고객 상환 | `POST /api/loans/{loanAccountId}/repayments` |
| 배치 | 일마감 | `POST /api/batch/daily-closing` |
| 배치 | 자동 이체 상환 | `POST /api/batch/auto-debit-repayment` |
| 배치 | 자동 이체 상환 재시작 · 실패 처리 | `POST /api/batch/auto-debit-repayment/executions/{jobExecutionId}/restart` |
| | | `POST /api/batch/auto-debit-repayment/job-failures/{jobFailureId}/resolve` |
| 스케줄러 | 일마감 · 자동 이체 상환 · 집금 결과 재조회 | 정해진 시각에 자동 실행 |

외부 이체는 [firmbanking-mock](https://github.com/Loan-Repayment-System/firmbanking-mock) 서버가 맡습니다.

## 기술 스택

| 항목 | 선택 |
|---|---|
| 언어 · 프레임워크 | Java 17, Spring Boot 3.5.16 (Web, Validation, Batch) |
| 영속성 · DB | MyBatis, MySQL 8.4, Flyway |
| 테스트 | JUnit 5, AssertJ, Mockito, Spring Batch Test, Testcontainers |
| 부하 테스트 | `load-test/` |
| CI | GitHub Actions |

## 실행 방법

```bash
cp .env.sample .env
docker compose up -d      # 로컬 MySQL (스키마는 앱이 뜰 때 Flyway가 넣습니다)
./gradlew bootRun         # http://localhost:8080, 기본 프로필 local
./gradlew build           # 컴파일 + 테스트 + jar 패키징 (Docker 필요, Testcontainers)
```
