-- V26 会计分类与分录规则 accounting_class / accounting_rule / accounting_rule_field
--      （P4-03BE / issue 03：场景分类、逐行分录取值、事件级冻结快照配置侧）
-- 依据：概要设计 §5.1（事件→分类→规则）、§5.2（事件级冻结产品抓手：财务只面对会计事件一个
--       冻结动作，事件冻结即整体固化——分类/规则无独立 FROZEN，status 仅 DRAFT/DISABLED）、
--       §5.3（同一子事件的分类条件必须能确定唯一分类，零命中/多命中执行时记失败；
--       分类保存后子事件与凭证表绑定不可更改；一个会计规则代表一行分录，至少能形成一组完整凭证）、
--       §7.3（会计配置表 accounting_class/accounting_rule/accounting_rule_field）、
--       PRD §6.3/§6.4（分类头行与规则行字段；明细分类层被概要设计收敛为 accounting_class 多行场景）
-- 语义：会计分类=「子事件 × 凭证表 × 场景筛选条件」的记账分流单元（条件经既有 FilterEvaluator
--       结构化 AST 解释，不另写条件解释器）；会计规则=分类下的一行分录（display_order 定分录次序，
--       可选规则级筛选做进一步收窄）；分录取值行=凭证表字段 × 取值段（同一字段多行按 concat_order
--       拼接，数值字段单行配符号 +1/-1）。
-- 红线：事件级冻结把分类/分录/筛选/映射/值集与凭证表结构内联进 rule_release（第 4 条，运行时
--       不回查当前最新）；本表无金额列；取值常数 constant_value TEXT 执行期按凭证字段类型解析
--       （与 V18 data_rule_field 同款）；禁浮点（第 1 条）。
-- 与 PRD 的差异（概要设计最高权威）：① 明细分类层收敛为 accounting_class 多行场景（概要设计
--       §5.3「同一子事件的分类条件确定唯一分类」）；② 规则行「编码规则（系统时间日期）」不做——
--       红线第 8 条确定性（日期由批次显式传入）。
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS，无 DROP；accounting_event_id/sub_event_id 为
--       绑定身份（一经创建不可变，service 层拒绝修改）；voucher_template_id/filter_group_id/
--       mapping_def_id 为跨模块软引用（不加 FK）：存在性与停用状态由应用层保存/冻结校验兜底，
--       跨模块删除语义不与属主模块耦合（参照 data_rule 先例）
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

-- ========== 会计分类（场景 × 凭证表分流） ==========
CREATE TABLE IF NOT EXISTS accounting_class (
    -- 会计分类主键（会计规则按 class_id 挂接）
    id                    BIGSERIAL PRIMARY KEY,
    -- 分类编码，全局唯一
    code                  VARCHAR(64)  NOT NULL,
    -- 分类名称（全局不可重复语义由 code 唯一承载，name 供展示）
    name                  VARCHAR(128) NOT NULL,
    -- 描述（补充性说明）
    description           VARCHAR(512),
    -- 所属会计事件（绑定身份：一经创建不可变；软引用 rule.accounting_event）
    accounting_event_id   BIGINT       NOT NULL,
    -- 绑定子事件（保存后不可更改，BR-C3；软引用 rule.sub_event）
    sub_event_id          BIGINT       NOT NULL,
    -- 绑定凭证表（保存后不可更改，BR-C3；软引用 masterdata.voucher_template）
    voucher_template_id   BIGINT       NOT NULL,
    -- 场景筛选条件（软引用 rule.filter_group，可空=无条件命中；执行/预览经 FilterEvaluator 求值）
    filter_group_id       BIGINT,
    -- 有效期统一 [effective_from, effective_to)，空失效日表示长期有效（账务红线第 7 条）
    effective_from        DATE         NOT NULL,
    effective_to          DATE,
    -- 配置状态：DRAFT/DISABLED（无独立 FROZEN——事件级冻结产品抓手，§5.2；停用后不被事件快照内联）
    status                VARCHAR(16)  NOT NULL DEFAULT 'DRAFT'
                          CONSTRAINT chk_accounting_class_status
                              CHECK (status IN ('DRAFT', 'DISABLED')),
    -- 创建幂等 ID（部分唯一索引兜底并发）
    request_id            VARCHAR(64),
    -- 乐观锁版本号
    row_version           BIGINT       NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_accounting_class_code ON accounting_class (code);
CREATE UNIQUE INDEX IF NOT EXISTS uk_accounting_class_request_id
    ON accounting_class (request_id) WHERE request_id IS NOT NULL;
-- 按事件/子事件查分类（事件级快照打包与场景命中）
CREATE INDEX IF NOT EXISTS idx_accounting_class_event ON accounting_class (accounting_event_id);
CREATE INDEX IF NOT EXISTS idx_accounting_class_sub_event ON accounting_class (sub_event_id);

COMMENT ON TABLE accounting_class IS '会计分类（P4-03）：子事件×凭证表×场景筛选条件的记账分流单元；事件级冻结时内联进 rule_release，无独立 FROZEN（产品抓手 §5.2）';
COMMENT ON COLUMN accounting_class.status IS 'DRAFT/DISABLED：停用后不再被事件级快照内联，历史批次与快照仍可读取';

-- ========== 会计规则（分类下的一行分录） ==========
CREATE TABLE IF NOT EXISTS accounting_rule (
    -- 会计规则主键
    id                    BIGSERIAL PRIMARY KEY,
    -- 所属会计分类（聚合根；分类删除级联删规则与取值行）
    accounting_class_id   BIGINT       NOT NULL REFERENCES accounting_class (id),
    -- 规则编码（分类内唯一）
    code                  VARCHAR(64)  NOT NULL,
    -- 规则名称
    name                  VARCHAR(128) NOT NULL,
    -- 描述（补充性说明）
    description           VARCHAR(512),
    -- 规则级筛选（软引用 rule.filter_group，可空；分类条件命中后的进一步收窄）
    filter_group_id       BIGINT,
    -- 分录顺序（display_order 升序即凭证分录次序）
    display_order         INTEGER      NOT NULL DEFAULT 0,
    -- 有效期统一 [effective_from, effective_to)
    effective_from        DATE         NOT NULL,
    effective_to          DATE,
    -- 配置状态：DRAFT/DISABLED（同分类口径，无独立 FROZEN）
    status                VARCHAR(16)  NOT NULL DEFAULT 'DRAFT'
                          CONSTRAINT chk_accounting_rule_status
                              CHECK (status IN ('DRAFT', 'DISABLED')),
    request_id            VARCHAR(64),
    row_version           BIGINT       NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_accounting_rule_code ON accounting_rule (accounting_class_id, code);
CREATE UNIQUE INDEX IF NOT EXISTS uk_accounting_rule_request_id
    ON accounting_rule (request_id) WHERE request_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_accounting_rule_class ON accounting_rule (accounting_class_id);

COMMENT ON TABLE accounting_rule IS '会计规则（P4-03）：分类下的一行分录定义；取值行见 accounting_rule_field；事件级冻结时连同取值行内联';

-- ========== 分录取值行（凭证表字段 × 取值段） ==========
CREATE TABLE IF NOT EXISTS accounting_rule_field (
    -- 取值行主键
    id                    BIGSERIAL PRIMARY KEY,
    -- 所属会计规则
    accounting_rule_id    BIGINT       NOT NULL REFERENCES accounting_rule (id),
    -- 凭证表字段编码（V10 voucher_template_field.field_code，如 VALUE1；不手输，从凭证表字段元数据选择）
    voucher_field_code    VARCHAR(64)  NOT NULL,
    -- 取值方式：SOURCE_FIELD 来源视图列 / MAPPING 映射定义 / CONSTANT 常数
    value_method          VARCHAR(16)  NOT NULL
                          CONSTRAINT chk_accounting_rule_field_method
                              CHECK (value_method IN ('SOURCE_FIELD', 'MAPPING', 'CONSTANT')),
    -- 来源视图列（value_method=SOURCE_FIELD 时必填；事件来源视图列，不手输）
    source_field          VARCHAR(128),
    -- 映射定义（value_method=MAPPING 时必填，软引用 rule.mapping_def；映射 targetField 约定与凭证字段对应）
    mapping_def_id        BIGINT,
    -- 常数值（value_method=CONSTANT 时必填；执行期按凭证字段类型解析，禁浮点）
    constant_value        TEXT,
    -- 符号：凭证字段为数值/金额类型时可配 '-1' 取相反数（红冲场景），缺省 '+1'
    symbol                VARCHAR(4)   NOT NULL DEFAULT '+1'
                          CONSTRAINT chk_accounting_rule_field_symbol CHECK (symbol IN ('+1', '-1')),
    -- 拼接顺序：同一凭证字段多行取值段按 concat_order 升序拼接（字符型摘要等）
    concat_order          INTEGER      NOT NULL DEFAULT 0,
    -- 乐观锁版本号
    row_version           BIGINT       NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 同规则内同字段同拼接顺序唯一（拼接段定位）
CREATE UNIQUE INDEX IF NOT EXISTS uk_accounting_rule_field_seq
    ON accounting_rule_field (accounting_rule_id, voucher_field_code, concat_order);
CREATE INDEX IF NOT EXISTS idx_accounting_rule_field_rule ON accounting_rule_field (accounting_rule_id);

COMMENT ON TABLE accounting_rule_field IS '分录取值行（P4-03）：凭证表字段 × 取值段；SOURCE_FIELD 取事件来源视图列值、MAPPING 经映射定义、CONSTANT 常数；拼接与符号语义见注释';
