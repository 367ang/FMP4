-- V31 posting 投影三表：entry_daily_summary / subject_daily_activity / projection_ledger（P4-08）
-- 依据：概要设计 §7.7（汇总与余额算法）、§7.6-4（生效约束）/ §7.6-6（投影幂等）、§7.8（投影表索引）、任务包 08
-- 红线 3：凭证事实与投影同一本地事务（投影由调用方在凭证落库/复核/红冲/回滚事务内调用本模块投影服务）
-- 幂等：projection_ledger 对 (voucher_id, APPLY) 与 (voucher_id, REVERSE) 分别唯一（§7.6-6），重放只生效一次；
--       APPLY/REVERSE 严格对称（反向冲减同一维度行）；红冲负数行按自身维度 APPLY 负向值（R1 表示，无借贷互换）
-- 维度：entry_daily_summary 维度 = 日期 + 凭证表汇总字段（dimension_json 键序由 CanonicalJson 固定，
--       dimension_hash = SHA-256(dimension_json) 十六进制 64 字符）；固定维度顺序 + 单行 upsert 降低热点死锁
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS / CREATE OR REPLACE；无 DROP
-- 幂等执行：表结构 IF NOT EXISTS；guard 函数增强（科目末级校验）经 CREATE OR REPLACE 可重复执行

-- ========== entry_daily_summary：按日 + 凭证表汇总维度（汇总层 L4） ==========

CREATE TABLE IF NOT EXISTS entry_daily_summary (
    -- 投影行主键
    id               BIGSERIAL PRIMARY KEY,
    -- 单租户默认值（一期单组织单账套，随 voucher 维度携带）
    tenant_id        VARCHAR(64)   NOT NULL DEFAULT 'default',
    org_id           VARCHAR(64)   NOT NULL DEFAULT 'default',
    book_id          VARCHAR(64)   NOT NULL DEFAULT 'default',
    -- 会计日期（维度之一）
    accounting_date  DATE          NOT NULL,
    -- 汇总维度 JSON（键 = 凭证表汇总字段 field_code，CanonicalJson 键序固定；是否并入凭证表标识由调用方维度契约决定）
    dimension_json   JSONB         NOT NULL,
    -- 维度哈希 SHA-256(dimension_json)（十进制字符串金额与固定键序保证同维度同哈希）
    dimension_hash   VARCHAR(64)   NOT NULL,
    -- 借方/贷方合计（增量累加；红冲负数行 APPLY 负向值，回滚 REVERSE 对称冲减）
    debit_amount     NUMERIC(28,2) NOT NULL DEFAULT 0
                     CONSTRAINT chk_entry_daily_debit CHECK (debit_amount >= -99999999999999999999999999.99),
    credit_amount    NUMERIC(28,2) NOT NULL DEFAULT 0
                     CONSTRAINT chk_entry_daily_credit CHECK (credit_amount >= -99999999999999999999999999.99),
    row_version      BIGINT        NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    -- 维度唯一（同日同维度单行；并发 upsert 在此行级锁排队，固定维度顺序降低交叉死锁）
    CONSTRAINT uk_entry_daily_summary UNIQUE (tenant_id, org_id, book_id, accounting_date, dimension_hash)
);

CREATE INDEX IF NOT EXISTS idx_entry_daily_summary_date ON entry_daily_summary (accounting_date);

-- ========== subject_daily_activity：按日 + 科目 + 币种发生额（科目层 L5） ==========

CREATE TABLE IF NOT EXISTS subject_daily_activity (
    -- 投影行主键
    id               BIGSERIAL PRIMARY KEY,
    tenant_id        VARCHAR(64)   NOT NULL DEFAULT 'default',
    org_id           VARCHAR(64)   NOT NULL DEFAULT 'default',
    book_id          VARCHAR(64)   NOT NULL DEFAULT 'default',
    -- 会计日期
    accounting_date  DATE          NOT NULL,
    -- 末级科目（分录只落末级三级科目，触发器兜底 §7.7；父级科目仅由报表层汇总）
    subject_id       BIGINT        NOT NULL REFERENCES subject (id),
    -- 科目编码/名称快照（展示用途，不参与唯一键）
    subject_code     VARCHAR(64)   NOT NULL,
    subject_name     VARCHAR(128)  NOT NULL,
    -- 币种（维度之一）
    currency         VARCHAR(8)    NOT NULL,
    debit_amount     NUMERIC(28,2) NOT NULL DEFAULT 0
                     CONSTRAINT chk_subject_daily_debit CHECK (debit_amount >= -99999999999999999999999999.99),
    credit_amount    NUMERIC(28,2) NOT NULL DEFAULT 0
                     CONSTRAINT chk_subject_daily_credit CHECK (credit_amount >= -99999999999999999999999999.99),
    row_version      BIGINT        NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    -- §7.7 维度唯一：(tenant, org, book, 日期, 科目, 币种)
    CONSTRAINT uk_subject_daily_activity
        UNIQUE (tenant_id, org_id, book_id, accounting_date, subject_id, currency)
);

CREATE INDEX IF NOT EXISTS idx_subject_daily_subject_date
    ON subject_daily_activity (subject_id, accounting_date);

-- ========== projection_ledger：投影台账（幂等兜底，§7.6-6） ==========

CREATE TABLE IF NOT EXISTS projection_ledger (
    -- 台账主键
    id               BIGSERIAL PRIMARY KEY,
    -- 凭证
    voucher_id       BIGINT        NOT NULL REFERENCES voucher (id),
    -- 投影操作：APPLY 正向应用 / REVERSE 反向冲减，各自唯一（重放只生效一次）
    operation        VARCHAR(8)    NOT NULL
                     CONSTRAINT chk_projection_operation CHECK (operation IN ('APPLY', 'REVERSE')),
    applied_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    -- §7.6-6：(voucher_id, APPLY) 与 (voucher_id, REVERSE) 分别唯一——统一为组合唯一
    CONSTRAINT uk_projection_ledger UNIQUE (voucher_id, operation)
);

CREATE INDEX IF NOT EXISTS idx_projection_ledger_voucher ON projection_ledger (voucher_id);

-- ========== guard 增强：分录只落末级（三级）科目（§7.7，任务包 08） ==========

CREATE OR REPLACE FUNCTION posting_entry_line_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    v_kind   VARCHAR;
    v_source VARCHAR;
    v_level  SMALLINT;
BEGIN
    SELECT entry_kind, source_type INTO v_kind, v_source
    FROM voucher WHERE id = NEW.voucher_id;
    IF v_kind = 'NORMAL' AND NEW.amount <= 0 THEN
        RAISE EXCEPTION '普通凭证分录金额必须为正 (voucher_id=%, line_no=%, amount=%)',
            NEW.voucher_id, NEW.line_no, NEW.amount;
    END IF;
    IF v_source = 'SYSTEM' AND (NEW.target_record_id IS NULL OR NEW.rule_release_id IS NULL) THEN
        RAISE EXCEPTION '系统分录必须关联目标记录与规则快照 (voucher_id=%, line_no=%)',
            NEW.voucher_id, NEW.line_no;
    END IF;
    -- 分录只落末级（三级）科目：父级科目仅由报表层汇总，重复计入会翻倍（§7.7）
    SELECT level INTO v_level FROM subject WHERE id = NEW.subject_id;
    IF v_level IS NULL OR v_level <> 3 THEN
        RAISE EXCEPTION '分录科目必须为末级三级科目 (voucher_id=%, subject_id=%, level=%)',
            NEW.voucher_id, NEW.subject_id, v_level;
    END IF;
    RETURN NEW;
END;
$$;
