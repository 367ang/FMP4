-- V18 数据规则 data_rule / data_rule_field（P3-06 / issue #10：数据规则维护、发布 + 数据规则页）
-- 依据：概要设计 §4.2 / §7.4（数据引擎止于目标表：接口绑定 + 字段传递 + 筛选门控 + 插入/更新方式）、
--       §5.2（发布复用 rule_release 版本快照与 content_hash 规范序列化）、§10.3（数据配置）
-- 语义：数据规则把已发布接口绑定到目标表（一期仅 PAY_ORDER），配置字段传递行
--       （SOURCE_FIELD/CONSTANT/MAPPING 三种取值 + 金额符号 + 字段级更新旗标）、
--       记录级筛选门控（filter_group_id 引用 rule.filter_group，执行时条件不满足的记录不写目标）
--       与记录级插入/更新方式（update_existing：目标已有同键记录且状态为 NEW 时按规则更新）。
--       FROZEN 语义为「已发布」，发布经 rule 模块通用快照服务写 rule_release
--       （config_type='data_rule'），解冻为原地 FROZEN→DRAFT 状态 CAS，不新建行，历史由快照保留。
-- 红线：发布快照不可变（第 4 条）；状态迁移使用前置状态 + row_version 条件更新（第 5 条）；
--       本表无金额列；constant_value 为 TEXT，执行期按目标类型解析为 BigDecimal/日期字符串（禁浮点）
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS / ADD COLUMN IF NOT EXISTS / CREATE OR REPLACE VIEW，无 DROP；
--       interface_id 为绑定身份（NOT NULL FK，一经创建不可变，service 层拒绝修改）；
--       target_type 值域（一期仅 'PAY_ORDER'）由应用层校验兜底，不加 CHECK——便于后续目标类型
--       扩展免改约束（expand-only，新增枚举值不应触发迁移）；
--       filter_group_id / mapping_def_id 为跨模块软引用（不加 FK）：存在性由应用层保存校验 +
--       发布前校验兜底，跨模块删除语义不与 rule 模块耦合（参照 rule_release.config_id 先例）
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

-- ========== 数据规则头 ==========
CREATE TABLE IF NOT EXISTS data_rule (
    -- 数据规则主键
    id              BIGSERIAL PRIMARY KEY,
    -- 数据规则编码，全局唯一
    code            VARCHAR(64)  NOT NULL,
    -- 数据规则名称
    name            VARCHAR(128) NOT NULL,
    -- 描述（补充性说明）
    description     VARCHAR(512),
    -- 绑定接口（绑定身份：一经创建不可变；字段候选与来源校验以该接口 interface_field_def 为准）
    interface_id    BIGINT       NOT NULL REFERENCES interface_def (id),
    -- 目标业务类型（一期仅 'PAY_ORDER'，应用层校验兜底，见头部约束说明）
    target_type     VARCHAR(64)  NOT NULL,
    -- 记录级筛选门控（软引用 rule.filter_group，可空=不过滤；执行时条件不满足的记录不写目标）
    filter_group_id BIGINT,
    -- 记录级插入/更新方式：目标已有同键记录且状态为 NEW 时是否按规则更新
    update_existing BOOLEAN      NOT NULL DEFAULT FALSE,
    -- 配置状态（复用 rule 模块 ConfigStatus：DRAFT/FROZEN/DISABLED），FROZEN 语义为「已发布」
    status          VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    -- 创建幂等 ID（部分唯一索引兜底并发）
    request_id      VARCHAR(64),
    -- 乐观锁版本号（状态 CAS 用，见账务红线第 5 条）
    row_version     BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 数据规则编码全局唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_data_rule_code ON data_rule (code);
-- 创建幂等：同一 requestId 只允许一条（可空列部分唯一索引，与 V15 interface_def 同款）
CREATE UNIQUE INDEX IF NOT EXISTS uk_data_rule_request_id ON data_rule (request_id) WHERE request_id IS NOT NULL;
-- 按绑定接口查规则（接口删除保护需回查引用）
CREATE INDEX IF NOT EXISTS idx_data_rule_interface_id ON data_rule (interface_id);

-- ========== 字段传递行 ==========
CREATE TABLE IF NOT EXISTS data_rule_field (
    -- 字段行主键
    id                BIGSERIAL PRIMARY KEY,
    -- 所属数据规则
    data_rule_id      BIGINT       NOT NULL REFERENCES data_rule (id),
    -- 目标字段编码（候选来自 filter_field_meta 中 v_tgt_pay_order 暴露的字段，不手输列名）
    target_field      VARCHAR(64)  NOT NULL,
    -- 取值方式：SOURCE_FIELD 来源字段 / CONSTANT 常数 / MAPPING 映射定义
    source_type       VARCHAR(16)  NOT NULL
                      CONSTRAINT chk_data_rule_field_source_type
                          CHECK (source_type IN ('SOURCE_FIELD', 'CONSTANT', 'MAPPING')),
    -- 来源字段编码（source_type=SOURCE_FIELD 时必填；同规则内唯一，部分唯一索引兜底）
    source_field_code VARCHAR(64),
    -- 常数值（source_type=CONSTANT 时必填；执行期按目标类型解析：DECIMAL 十进制字符串 /
    -- DATE yyyy-MM-dd / BOOLEAN true/false）
    constant_value    TEXT,
    -- 映射定义（source_type=MAPPING 时必填，软引用 rule.mapping_def，存在性应用层校验兜底）
    mapping_def_id    BIGINT,
    -- 金额符号：目标字段为 DECIMAL 类型时可配 '-1' 表示取相反数（红冲场景），缺省 '+1'
    symbol            VARCHAR(4)   NOT NULL DEFAULT '+1'
                      CONSTRAINT chk_data_rule_field_symbol CHECK (symbol IN ('+1', '-1')),
    -- 字段级更新旗标：仅 update_existing=TRUE 时有意义（该字段是否参与按规则更新）
    update_flag       BOOLEAN      NOT NULL DEFAULT FALSE,
    -- 显示顺序：按 display_order 升序展示
    display_order     INTEGER      NOT NULL DEFAULT 0,
    -- 乐观锁版本号
    row_version       BIGINT       NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 同规则内目标字段唯一（一条规则对同一目标字段只配一行取值）
CREATE UNIQUE INDEX IF NOT EXISTS uk_data_rule_field_target ON data_rule_field (data_rule_id, target_field);
-- SOURCE_FIELD 行的来源字段编码同规则内唯一（部分唯一索引兜底并发）
CREATE UNIQUE INDEX IF NOT EXISTS uk_data_rule_field_source
    ON data_rule_field (data_rule_id, source_field_code) WHERE source_type = 'SOURCE_FIELD';
-- 按规则查字段行
CREATE INDEX IF NOT EXISTS idx_data_rule_field_rule_id ON data_rule_field (data_rule_id);

-- ========== 4. 目标字段元数据长度/精度补齐 + tgt_pay_order 币种列（P3-06 收尾） ==========

-- 4.1 filter_field_meta 补长度/精度两列：目标侧长度/精度相容性校验的元数据前提
--     （来源 CHAR length > 目标 length / 来源 DECIMAL precision > 目标 precision 拒绝，
--      防止执行期截断/精度丢失；条件组白名单不受影响）
ALTER TABLE filter_field_meta ADD COLUMN IF NOT EXISTS length INTEGER;
ALTER TABLE filter_field_meta ADD COLUMN IF NOT EXISTS precision INTEGER;

COMMENT ON COLUMN filter_field_meta.length IS '字段长度（CHAR/NUMBER 有意义，空=不校验；目标字段元数据，供数据规则相容性校验）';
COMMENT ON COLUMN filter_field_meta.precision IS '小数位数（仅 DECIMAL 有意义，空=不校验；目标字段元数据，供数据规则相容性校验）';

-- 4.2 PAY_ORDER 目标字段元数据回填（对照 V14 target_record/tgt_pay_order 实际列定义）：
--     biz_no→VARCHAR(128)、direction/currency→VARCHAR(16)、accounting_status→VARCHAR(24)、
--     amount→NUMERIC(28,2)；WHERE 精确到 field_name，可重复执行；
--     DATE 字段（trans_date/accounting_date）与无长度语义字段两列保持 NULL 不校验
UPDATE filter_field_meta SET length = 128, precision = NULL WHERE field_name = 'biz_no';
UPDATE filter_field_meta SET length = 16,  precision = NULL WHERE field_name = 'direction';
UPDATE filter_field_meta SET length = 16,  precision = NULL WHERE field_name = 'currency';
UPDATE filter_field_meta SET length = 24,  precision = NULL WHERE field_name = 'accounting_status';
UPDATE filter_field_meta SET length = NULL, precision = 2   WHERE field_name = 'amount';

-- 4.3 tgt_pay_order 补币种列 + v_tgt_pay_order 视图重建纳入 tpo.currency：
--     修复 V11 预置 currency 字段元数据但目标表无列的既有缺陷（07 数据规则执行依赖）
ALTER TABLE tgt_pay_order ADD COLUMN IF NOT EXISTS currency VARCHAR(16);

CREATE OR REPLACE VIEW v_tgt_pay_order AS
SELECT tr.id                  AS target_id,
       tr.target_type,
       tr.biz_no,
       tr.accounting_date,
       tr.accounting_status,
       tr.reversal_status,
       tr.remark,
       tr.source_record_key,
       tr.source_version,
       tpo.trans_date,
       tpo.amount,
       tpo.direction,
       tpo.currency
FROM target_record tr
JOIN tgt_pay_order tpo ON tpo.target_id = tr.id;
