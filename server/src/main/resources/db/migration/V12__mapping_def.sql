-- V12 映射定义：mapping_def / mapping_item（P2-12：映射定义 CRUD + 页面）
-- 依据：概要设计 §4.3（映射表格行编辑：目标字段、取值方式、来源字段、常数、映射、符号、拼接顺序）、
--       §5.1（值集 -> 映射配置关系）、§7.3（通用规则组 mapping_def/mapping_item）
-- 红线：本表无浮点列、无金额列；有效期统一 [effective_from, effective_to)（第 7 条）
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS，无 DROP；code 唯一、(mapping_id, target_field) 唯一
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

-- ========== 映射定义头 ==========
CREATE TABLE IF NOT EXISTS mapping_def (
    -- 映射定义主键（数据规则/会计规则按 mapping_id 引用，见概要设计 §5.1）
    id               BIGSERIAL PRIMARY KEY,
    -- 映射编码，全局唯一
    code             VARCHAR(64)  NOT NULL,
    -- 映射名称
    name             VARCHAR(128) NOT NULL,
    -- 配置状态（复用 rule 模块 ConfigStatus：DRAFT/FROZEN/DISABLED），本表以字符串存储
    status           VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    -- 有效期统一 [effective_from, effective_to)，空失效日表示长期有效（账务红线第 7 条）
    effective_from   DATE         NOT NULL,
    effective_to     DATE,
    -- 乐观锁版本号（状态 CAS 用，见账务红线第 5 条）
    row_version      BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 映射编码全局唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_mapping_def_code ON mapping_def (code);

-- ========== 映射行 ==========
CREATE TABLE IF NOT EXISTS mapping_item (
    -- 映射行主键
    id               BIGSERIAL PRIMARY KEY,
    -- 所属映射定义
    mapping_id       BIGINT       NOT NULL REFERENCES mapping_def (id),
    -- 目标字段名（字段名通过元数据选择，不手输列名，概要设计 §4.3）
    target_field     VARCHAR(128) NOT NULL,
    -- 取值方式：SOURCE（来源字段）/ CONSTANT（常数）/ VALUESET（值集映射）/ CONCAT（拼接）
    value_method     VARCHAR(16)  NOT NULL
                     CONSTRAINT chk_mapping_item_value_method
                         CHECK (value_method IN ('SOURCE', 'CONSTANT', 'VALUESET', 'CONCAT')),
    -- 来源字段名（取值方式为 SOURCE / CONCAT 时用）
    source_field     VARCHAR(128),
    -- 常数值（取值方式为 CONSTANT 时用）
    constant_value   VARCHAR(512),
    -- 值集引用（取值方式为 VALUESET 时引用 value_set(id)）
    value_set_id     BIGINT       REFERENCES value_set (id),
    -- 符号（如 + / × / 拼接符，预留，本期只存不解释）
    symbol           VARCHAR(16),
    -- 拼接顺序（取值方式为 CONCAT 时用）
    concat_order     INTEGER,
    -- 显示顺序：按 display_order 升序展示
    display_order    INTEGER      NOT NULL DEFAULT 0,
    -- 乐观锁版本号（状态 CAS 用，见账务红线第 5 条）
    row_version      BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 同一映射内目标字段唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_mapping_item_target_field ON mapping_item (mapping_id, target_field);

-- 按映射查映射行
CREATE INDEX IF NOT EXISTS idx_mapping_item_mapping_id ON mapping_item (mapping_id);
