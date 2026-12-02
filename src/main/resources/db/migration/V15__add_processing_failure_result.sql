-- ============================================================
-- V15: 처리 실패 기록에 결과·집금 요청·예외 추가
-- 자동 이체 상환과 재처리에서 담당자가 확인해야 할 실패를 남긴다.
-- ============================================================

CREATE TABLE failure_result (
    failure_result_id INT NOT NULL,
    name              VARCHAR(50) NOT NULL,
    created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (failure_result_id),
    UNIQUE KEY uq_failure_result_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO failure_result (failure_result_id, name) VALUES
    (1, 'Job 실패'),
    (2, '그 건만 건너뜀'),
    (3, '재처리 중단');

INSERT INTO failure_type (failure_type_id, name) VALUES
    (6, '자동 이체 상환 Job 실행 실패'),
    (7, '자동 이체 상환 대상 조회 실패'),
    (8, '갚을 금액 계산 실패'),
    (9, '상환 요청 실패'),
    (10, '집금 거절'),
    (11, '집금 결과 미확정'),
    (12, '상환 반영 실패');

-- 아직 기록한 행이 없으므로 failure_result_id를 NOT NULL로 바로 추가한다.
ALTER TABLE processing_failure
    ADD COLUMN failure_result_id     INT NOT NULL AFTER failure_type_id,
    ADD COLUMN collection_request_id BIGINT NULL AFTER repayment_schedule_id,
    ADD COLUMN exception_class       VARCHAR(255) NULL AFTER reason,
    ADD CONSTRAINT fk_processing_failure_failure_result
        FOREIGN KEY (failure_result_id) REFERENCES failure_result (failure_result_id),
    ADD CONSTRAINT fk_processing_failure_collection_request
        FOREIGN KEY (collection_request_id) REFERENCES collection_request (collection_request_id);
