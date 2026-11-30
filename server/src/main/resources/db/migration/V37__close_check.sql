-- V37 reporting 关账检查表：close_check_run / close_check_item / close_check_summary / close_check_snapshot
-- （工单 14，ADR-0007：关账检查以批次项承载六类检查，快照不可变、不存处理状态）
-- 依据：概要设计 §9.3（按实现同步修订）、ADR-0007、ADR-0003 批处理分层
-- 表属主：reporting（run/item/summary/snapshot 四表均归 reporting；batch_job/batch_item 仍属 job）
-- 批次分层：run.batch_id 与 batch_job 1:1（与 accounting_batch 同款），状态/计数/重试的唯一来源是 batch_job；
--           run.status 是检查结果语义（HAS_EXCEPTIONS/CHECK_PASSED/FAILED），不是批次执行状态
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS / CREATE OR REPLACE；无 DROP
-- 幂等：全部对象 IF NOT EXISTS / CREATE OR REPLACE 可重复执行

-- ========== close_check_run：一次关账检查运行（batch_id 1:1，request_id 幂等） ==========
-- status：PENDING 待执行（创建时）/ RUNNING 执行中（prepare）/ CHECK_PASSED 检查通过 /
--         HAS_EXCEPTIONS 存在异常 / FAILED 存在执行失败的检查类（技术失败，重跑补做后恢复终态）
-- 提示项口径（§9.3）：提示项命中计入 advisory、不计入异常、不阻断通过——run 终态仅由阻断异常决定

CREATE TABLE IF NOT EXISTS close_check_run (
    -- 运行主键
    id            BIGSERIAL   PRIMARY KEY,
    -- 检查期间 yyyy-MM（自然月，§9.3）
    period        CHAR(7)     NOT NULL
                  CONSTRAINT chk_close_check_run_period CHECK (period ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    -- 创建幂等键（API 命令 requestId：可选，重复提交返回原运行；空值不约束）
    request_id    VARCHAR(64),
    -- batch_job.id（1:1 业务扩展行，不复制批次状态与计数）
    batch_id      BIGINT      NOT NULL REFERENCES batch_job (id),
    -- 检查结果状态（批次执行状态以 batch_job 为唯一来源，本列是业务结论）
    status        VARCHAR(20) NOT NULL DEFAULT 'PENDING'
                  CONSTRAINT chk_close_check_run_status
                  CHECK (status IN ('PENDING', 'RUNNING', 'CHECK_PASSED', 'HAS_EXCEPTIONS', 'FAILED')),
    started_at    TIMESTAMPTZ,
    finished_at   TIMESTAMPTZ,
    created_by    VARCHAR(64) NOT NULL,
    -- 状态 CAS 条件更新（红线 5）
    row_version   BIGINT      NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- requestId 幂等兜底（并发创建由唯一索引兜底，重复返回原运行；允许不传 requestId 多次检查）
CREATE UNIQUE INDEX IF NOT EXISTS uk_close_check_run_request
    ON close_check_run (request_id) WHERE request_id IS NOT NULL;
-- 历史运行列表（期间 + 时间倒序）
CREATE INDEX IF NOT EXISTS idx_close_check_run_period ON close_check_run (period, created_at DESC);

-- ========== close_check_item：六类检查逐项结果（每类一行，可重跑补做） ==========
-- status：PENDING 待执行 / RUNNING 执行中 / PASSED 通过（含仅提示项命中）/ EXCEPTION 存在阻断异常
-- item_key = check_type（批次项键；批次层 batch_item.item_key 同值，重跑幂等声明）
-- result_message：命中摘要（编号/单据号/金额等最小字段，截断保护）或提示项说明

CREATE TABLE IF NOT EXISTS close_check_item (
    -- 逐项结果主键
    id             BIGSERIAL   PRIMARY KEY,
    -- 所属运行
    run_id         BIGINT      NOT NULL REFERENCES close_check_run (id),
    -- 检查类型（六类之一，见 CloseCheckType）
    check_type     VARCHAR(32) NOT NULL
                   CONSTRAINT chk_close_check_item_type CHECK (check_type IN (
                       'UNREVIEWED_VOUCHERS', 'UNBALANCED_VOUCHERS', 'ROLLBACK_PROJECTION_MISMATCH',
                       'GENERATED_ERROR_RECORDS', 'INTERFACE_FAILED_LINES', 'UNGENERATED_RECORDS')),
    -- 批次项键（= check_type；BatchHandler.selectItemKeys 返回值）
    item_key       VARCHAR(32) NOT NULL,
    -- 逐项状态（不承载快照语义：快照在 close_check_snapshot，本行是检查过程结果）
    status         VARCHAR(12) NOT NULL DEFAULT 'PENDING'
                   CONSTRAINT chk_close_check_item_status
                   CHECK (status IN ('PENDING', 'RUNNING', 'PASSED', 'EXCEPTION')),
    -- 命中摘要（阻断异常或提示项说明；超长截断由应用层保证）
    result_message VARCHAR(1024),
    -- 逐项状态 CAS（红线 5）
    row_version    BIGINT      NOT NULL DEFAULT 0,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- 每运行每类一行
    CONSTRAINT uk_close_check_item UNIQUE (run_id, check_type)
);

-- ========== close_check_summary：六类计数（每运行每类一行） ==========
-- 计数口径（§9.3）：total = 本类扫描的候选对象数；exception = 命中阻断异常数；
-- advisory = 提示项命中数（提示项不计入异常，不阻断通过）；passed = total − exception − advisory

CREATE TABLE IF NOT EXISTS close_check_summary (
    -- 计数行主键
    id         BIGSERIAL   PRIMARY KEY,
    -- 所属运行
    run_id     BIGINT      NOT NULL REFERENCES close_check_run (id),
    -- 检查类型（与 close_check_item.check_type 同域）
    check_type VARCHAR(32) NOT NULL
               CONSTRAINT chk_close_check_summary_type CHECK (check_type IN (
                   'UNREVIEWED_VOUCHERS', 'UNBALANCED_VOUCHERS', 'ROLLBACK_PROJECTION_MISMATCH',
                   'GENERATED_ERROR_RECORDS', 'INTERFACE_FAILED_LINES', 'UNGENERATED_RECORDS')),
    total      BIGINT      NOT NULL DEFAULT 0,
    passed     BIGINT      NOT NULL DEFAULT 0,
    exception  BIGINT      NOT NULL DEFAULT 0,
    advisory   BIGINT      NOT NULL DEFAULT 0,
    -- 每运行每类一行
    CONSTRAINT uk_close_check_summary UNIQUE (run_id, check_type)
);

-- ========== close_check_snapshot：不可变检查快照（每运行一份，写入后拒绝 UPDATE/DELETE） ==========
-- content_json：该期间检查输入摘要（期间边界、凭证数、目标记录数、接口行数）——
-- prepare 时一次写入，此后不再更新；重新检查产生新的运行与新的快照（ADR-0007）
-- 不可变性由触发器兜底（照 V29 借贷平衡触发器写法：拦截一切绕过应用的写路径）

CREATE TABLE IF NOT EXISTS close_check_snapshot (
    -- 所属运行（每运行一份快照，run_id 唯一）
    run_id       BIGINT      PRIMARY KEY REFERENCES close_check_run (id),
    -- 快照内容（JSONB）
    content_json JSONB       NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 快照不可变触发器（ADR-0007：快照写入后不再更新）：UPDATE/DELETE 一律拒绝。
-- 普通触发器支持 CREATE OR REPLACE，迁移可重复执行
CREATE OR REPLACE FUNCTION close_check_snapshot_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '检查快照不可变：close_check_snapshot 不允许 %（run_id=%）',
        TG_OP,
        CASE WHEN TG_OP = 'DELETE' THEN OLD.run_id ELSE NEW.run_id END;
END;
$$;

CREATE OR REPLACE TRIGGER trg_close_check_snapshot_immutable
BEFORE UPDATE OR DELETE ON close_check_snapshot
FOR EACH ROW EXECUTE FUNCTION close_check_snapshot_immutable();
