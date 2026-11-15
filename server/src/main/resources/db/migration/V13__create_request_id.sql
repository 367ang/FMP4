-- V13：subject/voucher_template/filter_group/mapping_def 增加创建命令幂等键 request_id
-- 依据：概要设计 §10.1（创建命令携带 requestId，服务端唯一防重）
-- 约束：expand-only、向后兼容；仅 ADD COLUMN + 部分唯一索引，不改既有数据语义

ALTER TABLE subject
    ADD COLUMN request_id VARCHAR(64);

ALTER TABLE voucher_template
    ADD COLUMN request_id VARCHAR(64);

ALTER TABLE filter_group
    ADD COLUMN request_id VARCHAR(64);

ALTER TABLE mapping_def
    ADD COLUMN request_id VARCHAR(64);

-- 幂等防重：同一 request_id 仅首次生效；历史数据 request_id 为 NULL，不参与唯一约束
CREATE UNIQUE INDEX uk_subject_request_id
    ON subject (request_id)
    WHERE request_id IS NOT NULL;

CREATE UNIQUE INDEX uk_voucher_template_request_id
    ON voucher_template (request_id)
    WHERE request_id IS NOT NULL;

CREATE UNIQUE INDEX uk_filter_group_request_id
    ON filter_group (request_id)
    WHERE request_id IS NOT NULL;

CREATE UNIQUE INDEX uk_mapping_def_request_id
    ON mapping_def (request_id)
    WHERE request_id IS NOT NULL;
