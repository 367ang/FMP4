-- V11 条件组结构化 AST 建模：filter_group / filter_condition / filter_field_meta（P2-05：条件组 AST + CRUD）
-- 依据：概要设计 §4.3（字段名通过元数据选择，不手输列名；AND/OR 嵌套 + 类型化操作符）、
--       §5.4（普通条件由后端解释结构化 AST，字段与操作符均经类型检查）、§7.3（通用规则组 filter_group/filter_condition）
-- 红线：金额无涉，本表无浮点列；value 本期只存不解释（解释归 P2-11）；有效期统一 [effective_from, effective_to)（第 7 条）
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS；code 唯一、(field_name) 唯一；无 DROP
-- 幂等：全部 CREATE ... IF NOT EXISTS；种子数据 ON CONFLICT DO NOTHING

-- ========== 条件组头 ==========
CREATE TABLE IF NOT EXISTS filter_group (
    -- 条件组主键（数据规则/会计分类/分录规则按 group_id 引用）
    id               BIGSERIAL PRIMARY KEY,
    -- 条件组编码，全局唯一
    code             VARCHAR(64)  NOT NULL,
    -- 条件组名称
    name             VARCHAR(128) NOT NULL,
    -- 组内子项间逻辑：AND / OR（子项为叶子条件或嵌套子组）
    logic            VARCHAR(4)   NOT NULL DEFAULT 'AND'
                     CONSTRAINT chk_filter_group_logic CHECK (logic IN ('AND', 'OR')),
    -- 父条件组（NULL=顶层，支持组嵌套，形成 AST）
    parent_group_id  BIGINT       NULL REFERENCES filter_group (id),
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

-- 条件组编码全局唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_filter_group_code ON filter_group (code);

-- 按父条件组查子组（组嵌套 AST）
CREATE INDEX IF NOT EXISTS idx_filter_group_parent_group_id ON filter_group (parent_group_id);

-- ========== 条件叶子 ==========
CREATE TABLE IF NOT EXISTS filter_condition (
    -- 条件主键
    id               BIGSERIAL PRIMARY KEY,
    -- 所属条件组
    group_id         BIGINT       NOT NULL REFERENCES filter_group (id),
    -- 字段名（须通过 filter_field_meta 元数据白名单校验，不手输列名，概要设计 §4.3）
    field_name       VARCHAR(128) NOT NULL,
    -- 类型化操作符：EQ/NE/GT/GE/LT/LE/BETWEEN/IN/LIKE/CONTAINS/IS_NULL/NOT_NULL
    operator         VARCHAR(16)  NOT NULL
                     CONSTRAINT chk_filter_condition_operator
                         CHECK (operator IN ('EQ', 'NE', 'GT', 'GE', 'LT', 'LE', 'BETWEEN', 'IN',
                                            'LIKE', 'CONTAINS', 'IS_NULL', 'NOT_NULL')),
    -- 条件值：BETWEEN 存两值以半角逗号分隔；IN 存逗号分隔多值；
    -- IS_NULL/NOT_NULL 时为空；本期只存不解释（解释归 P2-11）
    value            VARCHAR(512),
    -- 显示顺序：按 display_order 升序展示
    display_order    INTEGER      NOT NULL DEFAULT 0,
    -- 乐观锁版本号（状态 CAS 用，见账务红线第 5 条）
    row_version      BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 按条件组查叶子条件
CREATE INDEX IF NOT EXISTS idx_filter_condition_group_id ON filter_condition (group_id);

-- ========== 字段名元数据最小表（本期白名单；P3 由真实目标字段元数据取代） ==========
CREATE TABLE IF NOT EXISTS filter_field_meta (
    -- 字段元数据主键
    id               BIGSERIAL PRIMARY KEY,
    -- 字段名（唯一，白名单键）
    field_name       VARCHAR(128) NOT NULL,
    -- 值类型：CHAR / NUMBER / DECIMAL / DATE / BOOLEAN
    field_type       VARCHAR(16)  NOT NULL
                     CONSTRAINT chk_filter_field_meta_type
                         CHECK (field_type IN ('CHAR', 'NUMBER', 'DECIMAL', 'DATE', 'BOOLEAN')),
    -- 字段说明（财务口径含义）
    description      VARCHAR(512)
);

-- 字段名唯一，数据库兜底（白名单键）
CREATE UNIQUE INDEX IF NOT EXISTS uk_filter_field_meta_field_name ON filter_field_meta (field_name);

-- 预置演示字段（P3 由真实目标字段元数据取代）
INSERT INTO filter_field_meta (field_name, field_type, description)
VALUES
    ('amount',     'DECIMAL', '金额（本位币）'),
    ('trans_date', 'DATE',    '业务日期'),
    ('direction',  'CHAR',    '借贷方向（DR/CR）'),
    ('currency',   'CHAR',    '币种'),
    ('biz_no',     'CHAR',    '业务单据号')
ON CONFLICT (field_name) DO NOTHING;
