-- V29 posting 凭证事实层：voucher / entry_line（P4-07：凭证落库、按月编号与借贷完整性）
-- 依据：概要设计 §7.5（凭证与分录关键字段）、§7.6（不变量 1 单记录防重 / 2 红冲防重 / 3 借贷平衡 / 5 来源完整）、
--       §7.8（索引：凭证号唯一、(accounting_date, voucher_no)、冲销互链）、§6.5（统一冲销凭证，ADR-0005）、§6.7（编号格式）
-- 红线 1：金额 NUMERIC(28,2)；普通凭证分录恒正、红冲行（entry_kind=REVERSAL）允许为负——应用层校验 + 行级触发器双层表达
-- 红线 2：三态分离 review_status / effective_status / reversal_status 独立列 + 合法组合 CHECK 固化，不得混用
-- 红线 3：凭证事实与汇总投影同事务写入（投影表 V31 建，由调用方在同一本地事务内编排）
-- 红线 5：row_version 列供状态 CAS 条件更新（条件更新 SQL 在 posting service 层实现）
-- 红线 6：冲销互链 reversal_of_voucher_id；有效红冲唯一（部分唯一索引，人工红冲与数据驱动冲销共用、先到先得）
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS / CREATE OR REPLACE；无 DROP
-- 说明：
--   event_id 指向 accounting_event（rule 段 V23~V27 创建，跨分支迁移不声明 FK，索引兜底查询）；
--   tenant_id / org_id / book_id 一期单组织单账套统一 'default'（§7.5 身份组；多组织二期重做，§6.7）；
--   金额符号与来源完整的行级触发器、借贷平衡的语句级触发器为数据库层兜底（§7.6-3 等价数据库校验），
--   正常写入走 posting 落库服务（应用层先校验），触发器拦截绕过应用的写路径。

-- ========== voucher：凭证头（账务事实层） ==========

CREATE TABLE IF NOT EXISTS voucher (
    -- 凭证主键
    id               BIGSERIAL PRIMARY KEY,
    -- 单租户默认值（一期单组织单账套；多组织二期重做，概要设计 §6.7）
    tenant_id        VARCHAR(64)  NOT NULL DEFAULT 'default',
    -- 默认组织（一期单组织）
    org_id           VARCHAR(64)  NOT NULL DEFAULT 'default',
    -- 默认账套（一期单账套）
    book_id          VARCHAR(64)  NOT NULL DEFAULT 'default',
    -- 凭证号 SYS-yyyyMM-000001 / MAN-yyyyMM-000001（§6.7；voucher_sequence 原子分配，号码不复用）
    voucher_no       VARCHAR(32)  NOT NULL,
    -- 编号族：SYS（系统）/ MAN（手工）；红冲凭证沿用原凭证编号族（§6.5 条 6）
    voucher_family   VARCHAR(8)   NOT NULL
                     CONSTRAINT chk_voucher_family CHECK (voucher_family IN ('SYS', 'MAN')),
    -- 会计日期（红冲时 = 红冲日期，落取消/红冲事实发生期间，§6.5 条 2）
    accounting_date  DATE         NOT NULL,
    -- 会计月份 yyyyMM（取会计日期所在月；字典序 = 时间序，编号与期间口径共用）
    accounting_month CHAR(6)      NOT NULL
                     CONSTRAINT chk_voucher_month CHECK (accounting_month ~ '^[0-9]{6}$'),
    -- 复核状态（手工凭证复核专用；系统凭证 NOT_REQUIRED，概要设计 §6.6）
    review_status    VARCHAR(16)  NOT NULL
                     CONSTRAINT chk_voucher_review CHECK (review_status IN ('NOT_REQUIRED', 'PENDING', 'APPROVED', 'REJECTED')),
    -- 生效状态：INACTIVE 未复核不进汇总 / EFFECTIVE 进入有效账表 / ROLLED_BACK 回滚逻辑失效（不物理删除，§6.4）
    effective_status VARCHAR(16)  NOT NULL
                     CONSTRAINT chk_voucher_effective CHECK (effective_status IN ('INACTIVE', 'EFFECTIVE', 'ROLLED_BACK')),
    -- 红冲占用状态：NONE 未被红冲 / REVERSED 已有有效红冲（先到先得，查询层展示）
    reversal_status  VARCHAR(16)  NOT NULL
                     CONSTRAINT chk_voucher_reversal_status CHECK (reversal_status IN ('NONE', 'REVERSED')),
    -- 来源类型：SYSTEM（执行批/人工红冲命令生成）/ MANUAL（手工录入）
    source_type      VARCHAR(8)   NOT NULL
                     CONSTRAINT chk_voucher_source CHECK (source_type IN ('SYSTEM', 'MANUAL')),
    -- 来源：目标记录（手工凭证为空；红冲凭证数据驱动指向取消记录 B、人工红冲为空）
    target_record_id BIGINT       REFERENCES target_record (id),
    -- 来源：会计事件（accounting_event 由 rule 段 V23~V27 创建，跨分支不声明 FK）
    event_id         BIGINT,
    -- 来源：规则发布快照（红线 4：版本固定，运行时不回查当前最新配置）
    rule_release_id  BIGINT       REFERENCES rule_release (release_id),
    -- 来源：执行批次（batch_job.id；accounting_batch 为其 1:1 业务扩展表，§7.3）
    batch_id         BIGINT       REFERENCES batch_job (id),
    -- 凭证种类：NORMAL 正向 / REVERSAL 冲销（红线 6 统一冲销凭证模型，ADR-0005）
    entry_kind       VARCHAR(16)  NOT NULL
                     CONSTRAINT chk_voucher_entry_kind CHECK (entry_kind IN ('NORMAL', 'REVERSAL')),
    -- 原冲互链：冲销凭证指向被红冲的原凭证（有效红冲唯一，见下方部分唯一索引）
    reversal_of_voucher_id BIGINT REFERENCES voucher (id),
    -- 摘要（红冲摘要 = 原凭证号 + 原摘要 + 原会计日期，§6.5 条 2）
    summary          VARCHAR(512) NOT NULL,
    -- 审计：创建人；复核人/复核时间仅手工凭证复核填写
    created_by       VARCHAR(64)  NOT NULL,
    reviewed_by      VARCHAR(64),
    reviewed_at      TIMESTAMPTZ,
    -- 乐观锁版本号（红线 5：状态 CAS 条件更新）
    row_version      BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- 三态合法组合固化（红线 2）：系统生成即有效（NOT_REQUIRED+EFFECTIVE）、财务回滚失效（NOT_REQUIRED/APPROVED+ROLLED_BACK）；
    -- 手工保存 PENDING+INACTIVE、复核通过 APPROVED+EFFECTIVE、驳回 REJECTED+INACTIVE
    CONSTRAINT chk_voucher_status_combo CHECK (
        (review_status, effective_status) IN (
            ('NOT_REQUIRED', 'EFFECTIVE'),
            ('NOT_REQUIRED', 'ROLLED_BACK'),
            ('PENDING',      'INACTIVE'),
            ('APPROVED',     'EFFECTIVE'),
            ('APPROVED',     'ROLLED_BACK'),
            ('REJECTED',     'INACTIVE')
        )
    ),
    -- 红冲凭证自身不得再被红冲（红线 6：红冲凭证不得再次普通红冲）
    CONSTRAINT chk_voucher_reversal_self CHECK (
        entry_kind = 'NORMAL' OR reversal_status = 'NONE'
    )
);

-- §7.8：凭证号全局唯一（编号分配 + 数据库双兜底并发重号）
CREATE UNIQUE INDEX IF NOT EXISTS uk_voucher_no ON voucher (voucher_no);

-- §7.6-1 单记录防重：同一目标记录和事件最多一张有效正向凭证；
-- 回滚失效（ROLLED_BACK）后约束释放，修正后重新生成新凭证（不复用已作废凭证 ID）
CREATE UNIQUE INDEX IF NOT EXISTS uk_voucher_record_event
    ON voucher (target_record_id, event_id)
    WHERE entry_kind = 'NORMAL' AND effective_status <> 'ROLLED_BACK';

-- §7.6-2 红冲防重：同一原凭证最多一张有效红冲（人工红冲与数据驱动冲销共用，先到先得）；
-- 红冲凭证自身被回滚（ROLLED_BACK）后约束释放，原凭证可重新红冲（REVERSAL 联动恢复）
CREATE UNIQUE INDEX IF NOT EXISTS uk_voucher_reversal_active
    ON voucher (reversal_of_voucher_id)
    WHERE entry_kind = 'REVERSAL' AND effective_status <> 'ROLLED_BACK';

-- §7.8：凭证列表查询与冲销互链索引
CREATE INDEX IF NOT EXISTS idx_voucher_date_no ON voucher (accounting_date, voucher_no);
CREATE INDEX IF NOT EXISTS idx_voucher_review_status ON voucher (review_status);
-- 全量互链索引（含 ROLLED_BACK 红冲凭证；部分唯一索引只覆盖有效红冲）
CREATE INDEX IF NOT EXISTS idx_voucher_reversal_of ON voucher (reversal_of_voucher_id);
CREATE INDEX IF NOT EXISTS idx_voucher_batch ON voucher (batch_id);
CREATE INDEX IF NOT EXISTS idx_voucher_target_record ON voucher (target_record_id);

-- ========== entry_line：分录行 ==========

CREATE TABLE IF NOT EXISTS entry_line (
    -- 分录主键
    id               BIGSERIAL PRIMARY KEY,
    -- 所属凭证
    voucher_id       BIGINT        NOT NULL REFERENCES voucher (id),
    -- 行号（同一凭证内唯一，落库服务按序从 1 分配）
    line_no          INTEGER       NOT NULL
                     CONSTRAINT chk_entry_line_no CHECK (line_no > 0),
    -- 科目（分录只落末级三级科目，应用层校验，概要设计 §7.7）
    subject_id       BIGINT        NOT NULL REFERENCES subject (id),
    -- 科目编码快照（固化生成时科目，不回查当前主数据）
    subject_code     VARCHAR(64)   NOT NULL,
    -- 科目名称快照
    subject_name     VARCHAR(128)  NOT NULL,
    -- 借贷方向：DEBIT / CREDIT（事实层保留原方向，红冲取反金额不改方向，红线 6）
    direction        VARCHAR(8)    NOT NULL
                     CONSTRAINT chk_entry_line_direction CHECK (direction IN ('DEBIT', 'CREDIT')),
    -- 金额 NUMERIC(28,2)，一律 BigDecimal（红线 1）；0 金额无借贷意义，禁止
    amount           NUMERIC(28,2) NOT NULL
                     CONSTRAINT chk_entry_line_amount_nonzero CHECK (amount <> 0),
    -- 币种（借贷平衡按凭证 + 币种维度校验）
    currency         VARCHAR(8)    NOT NULL,
    -- 来源：目标记录（系统分录必填，行级触发器兜底 §7.6-5；手工分录为空）
    target_record_id BIGINT,
    -- 来源：规则快照（系统分录必填，行级触发器兜底；手工分录为空）
    rule_release_id  BIGINT,
    -- 凭证表动态字段（键 = field_code，值一律字符串：金额十进制字符串、日期 yyyy-MM-dd，红线 1；格式对齐 03BE 冻结快照）
    attrs            JSONB,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- 同一凭证内行号唯一
CREATE UNIQUE INDEX IF NOT EXISTS uk_entry_line_voucher_line ON entry_line (voucher_id, line_no);
CREATE INDEX IF NOT EXISTS idx_entry_line_voucher ON entry_line (voucher_id);
-- §7.8：科目日发生投影按 (subject, currency) 维度聚合
CREATE INDEX IF NOT EXISTS idx_entry_line_subject_currency ON entry_line (subject_id, currency);
CREATE INDEX IF NOT EXISTS idx_entry_line_target_record ON entry_line (target_record_id);

-- ========== 数据库层兜底触发器（§7.6-3 等价数据库校验） ==========

-- 行级守卫：普通凭证分录金额恒正、红冲行允许为负（红线 1 / §7.5）；
-- 系统分录来源完整——必须关联目标记录与规则快照（§7.6-5）。
CREATE OR REPLACE FUNCTION posting_entry_line_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    v_kind   VARCHAR;
    v_source VARCHAR;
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
    RETURN NEW;
END;
$$;

CREATE OR REPLACE TRIGGER trg_entry_line_guard
BEFORE INSERT OR UPDATE ON entry_line
FOR EACH ROW EXECUTE FUNCTION posting_entry_line_guard();

-- 借贷平衡延迟约束兜底（§7.6-3：延迟约束）：行级 CONSTRAINT TRIGGER DEFERRABLE INITIALLY DEFERRED，
-- 排队至事务提交时对受影响凭证逐 (voucher_id, currency) 校验——同凭证多行分录写入的中间状态不误报，
-- 提交时借贷不平即拒绝整个事务。应用层在落库服务先行校验（不平拒绝整个保存），本触发器
-- 拦截一切绕过应用写入的路径；DELETE 以 OLD 定位凭证，分录一期不可变（回滚逻辑失效、红冲新建凭证）。
-- 注意：constraint trigger 不支持 CREATE OR REPLACE，以 DO 块判断存在性保证迁移可重复执行。
CREATE OR REPLACE FUNCTION posting_check_voucher_balance() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    v_voucher_id BIGINT;
    v_bad RECORD;
BEGIN
    v_voucher_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.voucher_id ELSE NEW.voucher_id END;
    FOR v_bad IN
        SELECT l.currency,
               COALESCE(SUM(CASE WHEN l.direction = 'DEBIT' THEN l.amount END), 0) AS debit_sum,
               COALESCE(SUM(CASE WHEN l.direction = 'CREDIT' THEN l.amount END), 0) AS credit_sum
        FROM entry_line l
        WHERE l.voucher_id = v_voucher_id
        GROUP BY l.currency
        HAVING COALESCE(SUM(CASE WHEN l.direction = 'DEBIT' THEN l.amount END), 0)
            <> COALESCE(SUM(CASE WHEN l.direction = 'CREDIT' THEN l.amount END), 0)
    LOOP
        RAISE EXCEPTION '凭证借贷不平衡 (voucher_id=%, currency=%, 借方合计=%, 贷方合计=%)',
            v_voucher_id, v_bad.currency, v_bad.debit_sum, v_bad.credit_sum;
    END LOOP;
    RETURN NULL;
END;
$$;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_entry_line_balance' AND NOT tgisinternal) THEN
        CREATE CONSTRAINT TRIGGER trg_entry_line_balance
        AFTER INSERT OR UPDATE OR DELETE ON entry_line
        DEFERRABLE INITIALLY DEFERRED
        FOR EACH ROW EXECUTE FUNCTION posting_check_voucher_balance();
    END IF;
END;
$$;
