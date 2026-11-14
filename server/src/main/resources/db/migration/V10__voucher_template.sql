-- V10 凭证表头行结构 voucher_template / voucher_template_field（P2-04：凭证表定义 + 页面）
-- 依据：概要设计 §7.3（凭证结构：字段类型、必输、长度、精度、汇总方式、反冲标识）、
--       PRD §4.1 凭证表定义（头信息 + 行信息规则表）；状态复用 rule 模块 ConfigStatus（DRAFT/FROZEN/DISABLED，VARCHAR 存储）
-- 红线：有效期统一 [effective_from, effective_to)（第 7 条）；金额无涉，本表无浮点列（precision 仅为字段元数据）
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS；code 唯一、(template_id, field_code) 唯一；无 DROP
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

CREATE TABLE IF NOT EXISTS voucher_template (
    -- 凭证表主键（下游会计分类/分录规则按 template_id 引用）
    id               BIGSERIAL PRIMARY KEY,
    -- 凭证表编码，全局唯一
    code             VARCHAR(64)  NOT NULL,
    -- 凭证表名称
    name             VARCHAR(128) NOT NULL,
    -- 描述（补充性说明）
    description      VARCHAR(512),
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

-- 凭证表编码全局唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_voucher_template_code ON voucher_template (code);

CREATE TABLE IF NOT EXISTS voucher_template_field (
    -- 字段行主键
    id               BIGSERIAL PRIMARY KEY,
    -- 所属凭证表
    template_id      BIGINT       NOT NULL REFERENCES voucher_template (id),
    -- 通用字段（账务明细表标识业务属性的字段名，如 VALUE1）
    field_code       VARCHAR(64)  NOT NULL,
    -- 凭证表项目名称（财务口径含义的自定义文本）
    field_name       VARCHAR(128) NOT NULL,
    -- 值类型：CHAR（字符）/ NUMBER（数值）/ DECIMAL（金额）/ DATE（日期）/ BOOLEAN（布尔）
    field_type       VARCHAR(16)  NOT NULL
                     CONSTRAINT chk_voucher_template_field_type
                         CHECK (field_type IN ('CHAR', 'NUMBER', 'DECIMAL', 'DATE', 'BOOLEAN')),
    -- 是否必输：若配置必输而生成记账凭证时该字段为空则凭证生成错误
    required         BOOLEAN      NOT NULL DEFAULT FALSE,
    -- 字段长度（仅 CHAR 有意义）
    length           INTEGER,
    -- 小数位数（仅 DECIMAL 有意义，财务记账一般两位）
    precision        INTEGER,
    -- 汇总方式：如 SUM（累加）/ NONE（分组/不汇总），日期与字符默认分组
    summary_method   VARCHAR(16),
    -- 反冲标识：逆向账按此标志取相反数，其余字段与原正向账相同
    reversal_flag    BOOLEAN      NOT NULL DEFAULT FALSE,
    -- 显示顺序：修改/查看与被下游配置引用页面展示时据此排序
    display_order    INTEGER      NOT NULL DEFAULT 0,
    -- 乐观锁版本号（状态 CAS 用，见账务红线第 5 条）
    row_version      BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 同一凭证表内 field_code 唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_voucher_template_field_code
    ON voucher_template_field (template_id, field_code);

-- 按凭证表查字段行
CREATE INDEX IF NOT EXISTS idx_voucher_template_field_template_id
    ON voucher_template_field (template_id);
