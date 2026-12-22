# repayment-backend

- [가계대출 상품설명서](docs/reference/가계대출상품설명서.pdf)를 바탕으로 만든 대출금 상환 시스템의 대출 상환 서버입니다.
- 실무에서 생길 만한 문제 상황을 직접 가정하고 해결했습니다.
- 상환 기능의 신뢰성과 성능 향상이 중심입니다.

## 제공 기능

| 메서드 | 경로 | 하는 일 |
|---|---|---|
| GET | `/api/loans/{loanAccountId}` | 대출 상세 조회 |
| POST | `/api/loans/{loanAccountId}/repayments` | 상환 |
| POST | `/api/batch/daily-closing` | 일마감 배치 수동 실행 |
| POST | `/api/batch/auto-debit-repayment` | 자동 이체 상환 배치 수동 실행 |
| POST | `/api/batch/auto-debit-repayment/executions/{jobExecutionId}/restart` | 실패한 자동 이체 상환 배치 재시작 |
| POST | `/api/batch/auto-debit-repayment/job-failures/{jobFailureId}/resolve` | 자동 이체 상환 Job 실패를 해결 처리 |

| 스케줄러 | 주기 | 하는 일 |
|---|---|---|
| 일마감 배치 | 매일 00:00 | 대출 스케줄·상태를 판정하고 연체금을 쌓습니다 |
| 자동 이체 상환 배치 | 매일 09:00·13:00·16:00 | 자동 이체에 동의한 대출의 상환금을 출금합니다 |
| 미확정 집금 재처리 | 1분마다 | 결과를 모르는 집금을 다시 요청해 확정합니다 |

## 구조

```mermaid
flowchart LR
    U["사용자"] <-->|"상환 요청 / 응답"| S["대출 상환 서버"]
    M["관리자"] <-->|"수동 실행 / 결과 조회"| S
    S <-->|"이체 요청 / 응답"| T["이체 서버"]
```

사용자의 상환 요청을 받으면 대출 상환 서버가 이체 서버에 출금을 요청하고, 그 결과를 반영합니다.

| 저장소 | 역할 |
|---|---|
| repayment-backend | 대출 상환 서버. 상환 API, 일마감 배치, 자동 이체 상환 배치를 제공합니다 |
| [firmbanking-mock](https://github.com/Loan-Repayment-System/firmbanking-mock) | 이체 서버. 집금이체, 지급이체, 이체결과조회 API를 제공합니다 |

## 해결한 문제

| # | 문제 |
|---|---|
| 1 | [이체 응답 유실 시 이중 집금·반영 누락 방지](#1-이체-응답-유실-시-이중-집금반영-누락-방지) |
| 2 | [동시 이체 시 갱신 손실 방지](#2-동시-이체-시-갱신-손실-방지) |
| 3 | [자동 이체 상환 배치의 실패 대처와 재시작 설계](#3-자동-이체-상환-배치의-실패-대처와-재시작-설계) |
| 4 | [자동 이체 상환 배치의 실행 시간 단축](#4-자동-이체-상환-배치의-실행-시간-단축) |

### 1. 이체 응답 유실 시 이중 집금·반영 누락 방지

집금 요청을 트랜잭션 밖으로 빼고 요청마다 상태를 저장해, 결과를 모르는 건을 같은 거래 번호로 다시 요청해 확정합니다.

| 단계 | PR |
|---|---|
| 개선 전 구조 | [#119 집금 응답 유실 시 상환 미반영·이중 집금 재현](https://github.com/Loan-Repayment-System/repayment-backend/pull/119) |
| 해결 방향: 트랜잭션 분리<br>① 상태 저장 | [#126 상환 트랜잭션 분리 연결](https://github.com/Loan-Repayment-System/repayment-backend/pull/126) |
| ② 즉시 재요청 | [#128 집금 즉시 재요청](https://github.com/Loan-Repayment-System/repayment-backend/pull/128) |
| ③ 재처리 스케줄러 | [#140 미확정 집금 재처리 스케줄러](https://github.com/Loan-Repayment-System/repayment-backend/pull/140) |
| ④ 재처리 상한 | [#142 미확정 집금 재처리 상한](https://github.com/Loan-Repayment-System/repayment-backend/pull/142) |
| 검증 | [#160 부하 테스트 펌뱅킹 장애를 응답 지연으로 주입](https://github.com/Loan-Repayment-System/repayment-backend/pull/160) |

### 2. 동시 이체 시 갱신 손실 방지

같은 계좌를 바꾸는 이체를 잔액 조회부터 커밋까지 비관적 락으로 순차 처리합니다. 잠금 방식 5가지를 부하 테스트로 비교해 골랐고, 데드락은 잠금 순서를 고정해 막았습니다.

| 단계 | PR |
|---|---|
| 개선 전 구조 | [#65 동시 지급 시 출금이 사라지는 문제 재현](https://github.com/Loan-Repayment-System/firmbanking-mock/pull/65) |
| 해결 방법 선택: 선택한 방법 | [#75 비관적 락 적용](https://github.com/Loan-Repayment-System/firmbanking-mock/pull/75) |
| 해결 방법 선택: 비교용 | [#69 synchronized 적용](https://github.com/Loan-Repayment-System/firmbanking-mock/pull/69)<br>[#73 낙관적 락 적용](https://github.com/Loan-Repayment-System/firmbanking-mock/pull/73)<br>[#77 조건부 UPDATE 적용](https://github.com/Loan-Repayment-System/firmbanking-mock/pull/77)<br>[#79 Named Lock 적용](https://github.com/Loan-Repayment-System/firmbanking-mock/pull/79) |
| 해결 방법 선택: 부하 테스트 | [#81 계좌 동시성 부하 테스트를 새 구조에 맞게 수정](https://github.com/Loan-Repayment-System/firmbanking-mock/pull/81) |
| 적용 후 문제: 데드락<br>검증 | [#83 계좌 잠금 순서를 (은행코드, 계좌번호) 오름차순으로 고정](https://github.com/Loan-Repayment-System/firmbanking-mock/pull/83) |

### 3. 자동 이체 상환 배치의 실패 대처와 재시작 설계

실패 지점마다 retry, skip, Job 중단 기준을 정하고, 실패한 Job은 멈춘 chunk부터 재시작합니다.

| 단계 | PR |
|---|---|
| 배치 구조와 실패 지점 | [#170 자동 이체 상환 Job](https://github.com/Loan-Repayment-System/repayment-backend/pull/170) |
| 처리 기준<br>Spring Batch에서 retry 적용 | [#178 Step retry·skip](https://github.com/Loan-Repayment-System/repayment-backend/pull/178)<br>[#184 집금 응답 없음 3건 연속 시 Job 중단](https://github.com/Loan-Repayment-System/repayment-backend/pull/184) |
| 재시작 | [#207 재시작 API](https://github.com/Loan-Repayment-System/repayment-backend/pull/207)<br>[#214 재시작 통합 테스트](https://github.com/Loan-Repayment-System/repayment-backend/pull/214) |

### 4. 자동 이체 상환 배치의 실행 시간 단축

병목을 측정해 실행 시간의 68.3%가 이체 서버 응답 대기임을 확인하고, 파티셔닝으로 이체 호출을 병렬 처리합니다.

| 단계 | PR |
|---|---|
| 병목 측정 | [#225 상환 구간별 처리 시간 측정](https://github.com/Loan-Repayment-System/repayment-backend/pull/225) |
| 병렬 처리 방법 선택 | [#247 자동 이체 상환 Step 파티셔닝](https://github.com/Loan-Repayment-System/repayment-backend/pull/247) |
| 파티션 수 결정 | [#249 병렬 수와 커넥션 풀 크기를 환경변수로 받기](https://github.com/Loan-Repayment-System/repayment-backend/pull/249) |
| 결과 | [#255 파티션 수 32와 커넥션 풀 33을 기본 설정으로](https://github.com/Loan-Repayment-System/repayment-backend/pull/255) |

## 도메인 설계: 상환금 산정 로직

상품설명서의 조건을 대출 스케줄 판정, 대출 상태 판정, 상태 변화에 따른 처리의 세 단계로 구현합니다.

| 단계 | PR |
|---|---|
| 산정 흐름 | [#100 일마감 대출 스케줄 판정 Step](https://github.com/Loan-Repayment-System/repayment-backend/pull/100)<br>[#102 일마감 대출 상태 판정 Step](https://github.com/Loan-Repayment-System/repayment-backend/pull/102)<br>[#104 일마감 상태 변화 처리 Step](https://github.com/Loan-Repayment-System/repayment-backend/pull/104) |
| ① 대출 스케줄 판정 | [#26 상환 방법별 회차 원금·이자 계산기](https://github.com/Loan-Repayment-System/repayment-backend/pull/26) |
| ② 대출 상태 판정 | [#40 대출 상태 판정](https://github.com/Loan-Repayment-System/repayment-backend/pull/40) |
| ③ 상태 변화에 따른 처리 | [#60 상태 변화에 따른 처리](https://github.com/Loan-Repayment-System/repayment-backend/pull/60) |

## 기술 스택

| 분류 | 기술 |
|---|---|
| Language | Java 17 |
| Framework | Spring Boot 3.5, Spring Batch 5.2, MyBatis 3.5 |
| DB | MySQL 8.4 |
| 부하 테스트 · 모니터링 | k6, Prometheus, Grafana |
