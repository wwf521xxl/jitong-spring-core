-- 合报工序改为可配置：原来写死在 ReportingService.GROUP_PROCESS_NAMES。
CREATE TABLE group_processes (
    process_name VARCHAR(64) PRIMARY KEY,
    enabled      BOOLEAN                NOT NULL DEFAULT TRUE,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL
);

-- 与改造前硬编码的三个工序保持一致，避免升级后行为变化。
INSERT INTO group_processes (process_name, enabled, created_at) VALUES
    ('写真过板', TRUE, CURRENT_TIMESTAMP),
    ('写真亚克力加工', TRUE, CURRENT_TIMESTAMP),
    ('激光切割', TRUE, CURRENT_TIMESTAMP);
