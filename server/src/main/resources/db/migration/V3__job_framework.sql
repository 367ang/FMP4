-- V3 任务框架：scheduled_job / batch_job / batch_item / job_run / job_permit
-- 依据：概要设计 §7.3（执行组、支撑组）、§8.1（调度与并发）、§8.2（幂等层级）
-- 红线 5：所有状态迁移走前置状态 + row_version 的 CAS（应用层 SQL 保证），表上保留 row_version 列
-- expand-only：仅 CREATE，不含 DROP

-- ========== scheduled_job：计划定义（调度器只创建 batch_job，不直接执行业务） ==========
CREATE TABLE scheduled_job (
    id            BIGSERIAL PRIMARY KEY,
    job_code      VARCHAR(64)  NOT NULL,
    job_type      VARCHAR(64)  NOT NULL,
    cron          VARCHAR(64)  NOT NULL,
    params        JSONB,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    row_version   INTEGER      NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_scheduled_job_code ON scheduled_job (job_code);

-- ========== batch_job：执行批次（认领 + 租约 + 重试 + 状态机） ==========
-- status 取值：PENDING / RUNNING / SUCCEEDED / FAILED / INTERRUPTED
CREATE TABLE batch_job (
    id             BIGSERIAL PRIMARY KEY,
    job_type       VARCHAR(64)  NOT NULL,
    status         VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    params         JSONB,
    lock_until     TIMESTAMPTZ,
    locked_by      VARCHAR(128),
    retry_count    INTEGER      NOT NULL DEFAULT 0,
    error_message  VARCHAR(1024),
    scheduled_job_id BIGINT REFERENCES scheduled_job (id),
    started_at     TIMESTAMPTZ,
    finished_at    TIMESTAMPTZ,
    row_version    INTEGER      NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- §7.8：批次索引 (status, lock_until)，供 SKIP LOCKED 认领走索引
CREATE INDEX idx_batch_job_status_lock ON batch_job (status, lock_until);
CREATE INDEX idx_batch_job_type_status ON batch_job (job_type, status);

-- ========== batch_item：批次内明细（最小够用：记录键 + 处理状态 + 幂等依据） ==========
-- status 取值：PENDING / SUCCEEDED / FAILED / SKIPPED
CREATE TABLE batch_item (
    id             BIGSERIAL PRIMARY KEY,
    batch_id       BIGINT       NOT NULL REFERENCES batch_job (id),
    item_key       VARCHAR(256) NOT NULL,
    status         VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    result_message VARCHAR(1024),
    retry_count    INTEGER      NOT NULL DEFAULT 0,
    row_version    INTEGER      NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- 幂等兜底：同批次内同一 item_key 唯一，重跑时 ON CONFLICT 不重复执行
CREATE UNIQUE INDEX uk_batch_item_batch_key ON batch_item (batch_id, item_key);
CREATE INDEX idx_batch_item_batch_status ON batch_item (batch_id, status);

-- ========== job_run：每次实际运行的历史（认领/心跳/中断/完成均落一条） ==========
CREATE TABLE job_run (
    id             BIGSERIAL PRIMARY KEY,
    batch_id       BIGINT       NOT NULL REFERENCES batch_job (id),
    worker_id      VARCHAR(128) NOT NULL,
    status         VARCHAR(16)  NOT NULL,
    started_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    heartbeat_at   TIMESTAMPTZ,
    finished_at    TIMESTAMPTZ,
    error_message  VARCHAR(1024),
    row_version    INTEGER      NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_job_run_batch ON job_run (batch_id);

-- ========== job_permit：数据库运行许可（N8：异类全局上限 3，非每实例 3） ==========
-- 一张许可表 + slot_no CHECK + 唯一键 = 数据库层硬上限；全局并发上限改动只改 slot_no 范围
CREATE TABLE job_permit (
    slot_no     INTEGER      PRIMARY KEY CHECK (slot_no BETWEEN 1 AND 3),
    batch_id    BIGINT      NOT NULL REFERENCES batch_job (id),
    job_type    VARCHAR(64) NOT NULL,
    worker_id   VARCHAR(128) NOT NULL,
    acquired_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- 同一批次只持有一张许可（重跑/心跳不重复占用）
CREATE UNIQUE INDEX uk_job_permit_batch ON job_permit (batch_id);
