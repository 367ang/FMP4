-- V5：value_set 增加创建命令幂等键 request_id（P1-04-a 契约示例）
-- 依据：概要设计 §10.1（创建命令携带 requestId，服务端唯一防重）
-- 约束：expand-only、向后兼容；仅 ADD COLUMN + 部分唯一索引，不改既有数据语义

ALTER TABLE value_set
    ADD COLUMN request_id VARCHAR(64);

-- 幂等防重：同一 request_id 仅首次生效；历史数据 request_id 为 NULL，不参与唯一约束
CREATE UNIQUE INDEX uk_value_set_request_id
    ON value_set (request_id)
    WHERE request_id IS NOT NULL;
