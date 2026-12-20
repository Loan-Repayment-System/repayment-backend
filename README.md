# repayment-backend

가계대출 상품설명서를 바탕으로 만든 대출금 상환 시스템의 대출 상환 서버입니다.

- 실무에서 생길 만한 문제 상황을 직접 가정하고 해결했습니다.
- 상환 기능의 신뢰성과 성능 향상이 중심입니다.

| 저장소 | 역할 |
|---|---|
| repayment-backend | 대출 상환 서버. 상환 API, 일마감 배치, 자동 이체 상환 배치를 제공합니다 |
| [firmbanking-mock](https://github.com/Loan-Repayment-System/firmbanking-mock) | 이체 서버. 집금이체, 지급이체, 이체결과조회 API를 제공합니다 |

## 구조

```mermaid
flowchart LR
    U["사용자"] <-->|"상환 요청 / 응답"| S["대출 상환 서버"]
    M["관리자"] <-->|"수동 실행 / 결과 조회"| S
    S <-->|"이체 요청 / 응답"| T["이체 서버"]
```

사용자의 상환 요청을 받으면 대출 상환 서버가 이체 서버에 출금을 요청하고, 그 결과를 반영합니다.

## 해결한 문제

| # | 문제 | 결과 |
|---|---|---|
| 1 | [이체 응답 유실 시 이중 집금·반영 누락 방지](#1-이체-응답-유실-시-이중-집금반영-누락-방지) | 10분 장애 뒤 미확정 8,833건 2분 23초 만에 자동 복구 |
| 2 | [동시 이체 시 갱신 손실 방지](#2-동시-이체-시-갱신-손실-방지) | 잠금 방식 5가지를 부하 테스트로 비교해 선택 |
| 3 | [자동 이체 상환 배치의 실패 대처와 재시작 설계](#3-자동-이체-상환-배치의-실패-대처와-재시작-설계) | 실패 지점 5곳별 처리 기준 설계 |
| 4 | [자동 이체 상환 배치의 실행 시간 단축](#4-자동-이체-상환-배치의-실행-시간-단축) | 51분에서 2분으로 23.5배 단축 |

### 1. 이체 응답 유실 시 이중 집금·반영 누락 방지

집금 요청을 트랜잭션 밖으로 빼고 요청마다 상태를 저장해, 결과를 모르는 건을 같은 전문번호로 다시 요청해 확정합니다.

| 포트폴리오 섹션 | PR |
|---|---|
| 개선 전 구조 | [#111 펌뱅킹 집금 클라이언트](https://github.com/Loan-Repayment-System/repayment-backend/pull/111)<br>[#113 상환에서 펌뱅킹 집금 호출](https://github.com/Loan-Repayment-System/repayment-backend/pull/113)<br>[#119 집금 응답 유실 시 상환 미반영·이중 집금 재현](https://github.com/Loan-Repayment-System/repayment-backend/pull/119) |
| 해결 방향: 트랜잭션 분리<br>① 상태 저장 | [#123 집금 요청 테이블 추가](https://github.com/Loan-Repayment-System/repayment-backend/pull/123)<br>[#125 집금 요청 저장과 상환 반영 서비스](https://github.com/Loan-Repayment-System/repayment-backend/pull/125)<br>[#126 상환 트랜잭션 분리 연결](https://github.com/Loan-Repayment-System/repayment-backend/pull/126) |
| ② 즉시 재요청 | [#128 집금 즉시 재요청](https://github.com/Loan-Repayment-System/repayment-backend/pull/128)<br>[#162 펌뱅킹 처리 중·시스템 오류 응답을 결과 확인 중으로 처리](https://github.com/Loan-Repayment-System/repayment-backend/pull/162) |
| ③ 재처리 스케줄러 | [#134 집금 요청 재요청 시도 기록 컬럼](https://github.com/Loan-Repayment-System/repayment-backend/pull/134)<br>[#136 1번만 보내는 집금과 상환 완료 중복 변경 거절](https://github.com/Loan-Repayment-System/repayment-backend/pull/136)<br>[#138 집금 요청 재요청 1건 처리](https://github.com/Loan-Repayment-System/repayment-backend/pull/138)<br>[#140 미확정 집금 재처리 스케줄러](https://github.com/Loan-Repayment-System/repayment-backend/pull/140) |
| ④ 재처리 상한 | [#142 미확정 집금 재처리 상한](https://github.com/Loan-Repayment-System/repayment-backend/pull/142) |
| 검증 | [#144 펌뱅킹 장애 부하 테스트 k6 스크립트](https://github.com/Loan-Repayment-System/repayment-backend/pull/144)<br>[#146 부하 테스트용 지표 노출과 프로필](https://github.com/Loan-Repayment-System/repayment-backend/pull/146)<br>[#148 상태별 집금 요청 건수 지표](https://github.com/Loan-Repayment-System/repayment-backend/pull/148)<br>[#150 k6 스크립트에서 조회 시나리오 삭제](https://github.com/Loan-Repayment-System/repayment-backend/pull/150)<br>[#152 상환 서버 Dockerfile](https://github.com/Loan-Repayment-System/repayment-backend/pull/152)<br>[#154 부하 테스트 docker compose와 Prometheus·Grafana](https://github.com/Loan-Repayment-System/repayment-backend/pull/154)<br>[#156 부하 테스트 상환 DB 더미 데이터와 정합성 SQL](https://github.com/Loan-Repayment-System/repayment-backend/pull/156)<br>[#158 부하 테스트 펌뱅킹 장애 주입과 더미 데이터 추가](https://github.com/Loan-Repayment-System/repayment-backend/pull/158)<br>[#160 부하 테스트 펌뱅킹 장애를 응답 지연으로 주입](https://github.com/Loan-Repayment-System/repayment-backend/pull/160) |

### 2. 동시 이체 시 갱신 손실 방지

이체 서버에서 같은 계좌를 바꾸는 이체를 비관적 락으로 순차 처리합니다. 구현은 이체 서버 저장소에 있습니다.

PR 목록: [firmbanking-mock README](https://github.com/Loan-Repayment-System/firmbanking-mock#해결한-문제-동시-이체-시-갱신-손실-방지)

### 3. 자동 이체 상환 배치의 실패 대처와 재시작 설계

실패 지점마다 retry, skip, Job 중단 기준을 정하고, 실패한 Job은 멈춘 chunk부터 재시작합니다.

| 포트폴리오 섹션 | PR |
|---|---|
| 배치 구조와 실패 지점 | [#170 자동 이체 상환 Job](https://github.com/Loan-Repayment-System/repayment-backend/pull/170)<br>[#172 자동 이체 상환 Job 스케줄·수동 실행](https://github.com/Loan-Repayment-System/repayment-backend/pull/172) |
| 처리 기준<br>Spring Batch에서 retry 적용 | [#174 Reader 페이지 조회 재시도](https://github.com/Loan-Repayment-System/repayment-backend/pull/174)<br>[#178 Step retry·skip](https://github.com/Loan-Repayment-System/repayment-backend/pull/178)<br>[#180 대출 잠금 NOWAIT·집금 요청 저장 재시도](https://github.com/Loan-Repayment-System/repayment-backend/pull/180)<br>[#182 Writer 실패 예외별 처리](https://github.com/Loan-Repayment-System/repayment-backend/pull/182)<br>[#184 집금 응답 없음 3건 연속 시 Job 중단](https://github.com/Loan-Repayment-System/repayment-backend/pull/184)<br>[#186 상환 반영 데이터 오류 시 재처리 중단](https://github.com/Loan-Repayment-System/repayment-backend/pull/186) |
| 재시작 | [#199 Job 실패 테이블 추가](https://github.com/Loan-Repayment-System/repayment-backend/pull/199)<br>[#201 Job 실패 기록 남기기](https://github.com/Loan-Repayment-System/repayment-backend/pull/201)<br>[#203 앱 기동 시 STARTED JobExecution을 FAILED로 정리](https://github.com/Loan-Repayment-System/repayment-backend/pull/203)<br>[#207 재시작 API](https://github.com/Loan-Repayment-System/repayment-backend/pull/207)<br>[#210 기준일이 오늘인 JobExecution만 재시작](https://github.com/Loan-Repayment-System/repayment-backend/pull/210)<br>[#214 재시작 통합 테스트](https://github.com/Loan-Repayment-System/repayment-backend/pull/214) |

### 4. 자동 이체 상환 배치의 실행 시간 단축

실행 시간의 68.3%가 이체 서버 응답 대기임을 측정하고, 파티셔닝으로 이체 호출을 병렬 처리합니다.

| 포트폴리오 섹션 | PR |
|---|---|
| 병목 측정 | [#225 상환 구간별 처리 시간 측정](https://github.com/Loan-Repayment-System/repayment-backend/pull/225)<br>[#227 부하 테스트 프로필 p95·p99 측정](https://github.com/Loan-Repayment-System/repayment-backend/pull/227)<br>[#229 부하 테스트 데이터 생성 SQL](https://github.com/Loan-Repayment-System/repayment-backend/pull/229)<br>[#235 부하 테스트 서버별 compose](https://github.com/Loan-Repayment-System/repayment-backend/pull/235)<br>[#237 부하 테스트 모니터링](https://github.com/Loan-Repayment-System/repayment-backend/pull/237) |
| 병렬 처리 방법 선택 | [#247 자동 이체 상환 Step 파티셔닝](https://github.com/Loan-Repayment-System/repayment-backend/pull/247)<br>[#251 chunk 안 DB 호출의 커넥션 점유 수정](https://github.com/Loan-Repayment-System/repayment-backend/pull/251)<br>[#253 연체금 해소 UPDATE 잠금 범위 수정](https://github.com/Loan-Repayment-System/repayment-backend/pull/253) |
| 파티션 수 결정 | [#249 병렬 수와 커넥션 풀 크기를 환경변수로 받기](https://github.com/Loan-Repayment-System/repayment-backend/pull/249) |
| 결과 | [#255 파티션 수 32와 커넥션 풀 33을 기본 설정으로](https://github.com/Loan-Repayment-System/repayment-backend/pull/255) |

## 도메인 설계: 상환금 산정 로직

상품설명서의 조건을 대출 스케줄 판정, 대출 상태 판정, 상태 변화에 따른 처리의 세 단계로 구현합니다. 일마감 배치와 상환 API가 같은 판정 로직을 호출합니다.

| 포트폴리오 섹션 | PR |
|---|---|
| 산정 흐름 | [#100 일마감 대출 스케줄 판정 Step](https://github.com/Loan-Repayment-System/repayment-backend/pull/100)<br>[#102 일마감 대출 상태 판정 Step](https://github.com/Loan-Repayment-System/repayment-backend/pull/102)<br>[#104 일마감 상태 변화 처리 Step](https://github.com/Loan-Repayment-System/repayment-backend/pull/104) |
| ① 대출 스케줄 판정 | [#26 상환 방법별 회차 원금·이자 계산기](https://github.com/Loan-Repayment-System/repayment-backend/pull/26)<br>[#28 회차 확정에 쓸 적용 금리 결정](https://github.com/Loan-Repayment-System/repayment-backend/pull/28)<br>[#30 회차 상환금 확정](https://github.com/Loan-Repayment-System/repayment-backend/pull/30)<br>[#34 회차 하나의 대출 스케줄 판정](https://github.com/Loan-Repayment-System/repayment-backend/pull/34)<br>[#90 대출 단위 스케줄 판정](https://github.com/Loan-Repayment-System/repayment-backend/pull/90) |
| ② 대출 상태 판정 | [#36 대출 완제 확인](https://github.com/Loan-Repayment-System/repayment-backend/pull/36)<br>[#40 대출 상태 판정](https://github.com/Loan-Repayment-System/repayment-backend/pull/40)<br>[#44 대출 상태 판정 기록](https://github.com/Loan-Repayment-System/repayment-backend/pull/44) |
| ③ 상태 변화에 따른 처리 | [#32 연체 이자율·하루 연체금·하루 약정이자 계산 모듈](https://github.com/Loan-Repayment-System/repayment-backend/pull/32)<br>[#46 대출 계좌 상태 갱신](https://github.com/Loan-Repayment-System/repayment-backend/pull/46)<br>[#48 회차 연체금 쌓기](https://github.com/Loan-Repayment-System/repayment-backend/pull/48)<br>[#50 기한이익상실 전환](https://github.com/Loan-Repayment-System/repayment-backend/pull/50)<br>[#54 기한이익상실 연체금 쌓기](https://github.com/Loan-Repayment-System/repayment-backend/pull/54)<br>[#56 만기 경과 전환](https://github.com/Loan-Repayment-System/repayment-backend/pull/56)<br>[#58 만기 경과 연체금 쌓기](https://github.com/Loan-Repayment-System/repayment-backend/pull/58)<br>[#60 상태 변화에 따른 처리](https://github.com/Loan-Repayment-System/repayment-backend/pull/60) |

## 기술 스택

| 분류 | 기술 |
|---|---|
| Language | Java 17 |
| Framework | Spring Boot 3.5, Spring Batch 5.2, MyBatis 3.5 |
| DB | MySQL 8.4 |
| 부하 테스트 · 모니터링 | k6, Prometheus, Grafana |
