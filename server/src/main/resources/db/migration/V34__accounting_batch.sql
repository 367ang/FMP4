-- V34 accounting 执行批扩展表：accounting_batch / accounting_attempt（P4-06）
-- 依据：概要设计 §7.3（执行组会计扩展表：accounting_batch 与 batch_job 1:1、accounting_attempt 逐条处理历史）、
--       §6.2（执行批创建：固定 release_id；requestId 幂等）、红线 4（版本固定）与红线 5（CAS）
-- 表属主：accounting（batch_job/batch_item 属 job，业务扩展表与逐条处理历史属 accounting）
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS；无 DROP
-- 幂等：CREATE ... IF NOT EXISTS 可重复执行

-- ========== accounting_batch：执行批业务扩展（batch_job 1:1，不复制状态与计数） ==========
-- batch_job 是批次状态、计数与重试的唯一来源（概要设计 §7.3 表属主）；本表只存账务口径事实

CREATE TABLE IF NOT EXISTS accounting_batch (
    -- batch_job.id（1:1，主键即关联，不独立发号）
    batch_id            BIGINT       PRIMARY KEY REFERENCES batch_job (id),
    -- 执行时固定的规则发布快照（红线 4：重试沿用原版本，修正规则后必须新建执行批）
    release_id          BIGINT       NOT NULL REFERENCES rule_release (release_id),
    -- 会计事件（accounting_event 由 rule 段 V23~V27 创建，跨分支不声明 FK）
    accounting_event_id BIGINT       NOT NULL,
    -- 会计日期范围（选数：NEW + 来源筛选条件 + accounting_date ∈ 范围，§6.2）
    accounting_date_from DATE        NOT NULL,
    accounting_date_to  DATE         NOT NULL,
    -- 创建幂等键（API 命令 requestId：重复请求返回原批次）
    request_id          VARCHAR(64)  NOT NULL,
    created_by          VARCHAR(64)  NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 同一 requestId 幂等兜底（并发创建由唯一索引兜底，重复返回原批次）
CREATE UNIQUE INDEX IF NOT EXISTS uk_accounting_batch_request ON accounting_batch (request_id);
CREATE INDEX IF NOT EXISTS idx_accounting_batch_event ON accounting_batch (accounting_event_id, accounting_date_from);

-- ========== accounting_attempt：逐条处理历史（append-only，§7.3） ==========
-- status：SUCCEEDED / FAILED / SKIPPED（六失败分支等业务失败均记 FAILED + remark 可重试定位）
-- 每次实际处理追加一条，不更新（重跑产生新 attempt，处理历史完整保留）

CREATE TABLE IF NOT EXISTS accounting_attempt (
    -- 处理历史主键
    id               BIGSERIAL PRIMARY KEY,
    -- 所属执行批
    batch_id         BIGINT        NOT NULL REFERENCES accounting_batch (batch_id),
    -- 目标记录（本条 attempt 的处理对象）
    target_record_id BIGINT        NOT NULL,
    -- 处理时固定的规则快照（与批次一致，红线 4）
    release_id       BIGINT        NOT NULL,
    -- 处理结果：SUCCEEDED / FAILED / SKIPPED
    status           VARCHAR(24)   NOT NULL
                     CONSTRAINT chk_accounting_attempt_status CHECK (status IN ('SUCCEEDED', 'FAILED', 'SKIPPED')),
    -- 失败原因/结果摘要（完整 remark，§6.2：失败仅置 GENERATED_ERROR + 完整 remark）
    remark           VARCHAR(1024),
    -- 成功时生成的凭证（FAILED 为空；冲销路径为冲销凭证 V'）
    voucher_id       BIGINT,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_accounting_attempt_batch ON accounting_attempt (batch_id, target_record_id);
CREATE INDEX IF NOT EXISTS idx_accounting_attempt_target ON accounting_attempt (target_record_id);
