-- V8 科目表 subject（P2-02：三级科目树 + 列表/树查询）
-- 依据：概要设计 §7.3（主数据 subject：三级树、余额方向、有效期、引用约束；编码/属性/级别不可改）、
--       PRD §4.2（六类属性、余额方向、三级树）；状态复用 rule 模块 ConfigStatus（DRAFT/FROZEN/DISABLED，VARCHAR 存储）
-- 红线：有效期统一 [effective_from, effective_to)（第 7 条）；金额无涉，本表无浮点列
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS；编码唯一、parent_id/level/status 建索引；无 DROP
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

CREATE TABLE IF NOT EXISTS subject (
    -- 科目主键（分录按 subject_id 引用，见概要设计 §7.3）
    id               BIGSERIAL PRIMARY KEY,
    -- 上级科目，NULL 表示一级科目（三级树）
    parent_id        BIGINT,
    -- 科目编码，全局唯一且不可改（账务红线/概要设计 §7.3）
    code             VARCHAR(64)  NOT NULL,
    -- 科目名称
    name             VARCHAR(128) NOT NULL,
    -- 英文名称
    name_en          VARCHAR(128),
    -- 科目级别：1/2/3 三级，不可改
    level            SMALLINT     NOT NULL,
    -- 六类科目属性编码，取值「会计科目属性值集」，不可改
    attribute        VARCHAR(32)  NOT NULL,
    -- 余额方向：DEBIT / CREDIT，不可改
    balance_direction VARCHAR(8)  NOT NULL,
    -- 币种，取值「币种值集」
    currency         VARCHAR(8)   NOT NULL,
    -- 配置状态（复用 rule 模块 ConfigStatus：DRAFT/FROZEN/DISABLED），本表以字符串存储
    status           VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    -- 有效期统一 [effective_from, effective_to)，空失效日表示长期有效（账务红线第 7 条）
    effective_from   DATE         NOT NULL,
    effective_to     DATE,
    -- 说明
    remark           VARCHAR(512),
    -- 乐观锁版本号（状态 CAS 用，见账务红线第 5 条）
    row_version      BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 科目编码全局唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_subject_code ON subject (code);

-- 按上级科目查子树；按级别/状态过滤
CREATE INDEX IF NOT EXISTS idx_subject_parent_id ON subject (parent_id);
CREATE INDEX IF NOT EXISTS idx_subject_level ON subject (level);
CREATE INDEX IF NOT EXISTS idx_subject_status ON subject (status);
