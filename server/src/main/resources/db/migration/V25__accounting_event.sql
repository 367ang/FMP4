-- V25 会计事件与子事件 accounting_event / sub_event（P4-02BE / issue 02：会计事件配置后端）
-- 依据：概要设计 §5.1（事件来源→会计事件一对一）、§5.3（事件与来源一对一；子事件主键、公司段、
--       单据号和日期字段完整；冻结前完整性校验）、§6.3（处理单元=目标记录+会计事件；加载事件快照
--       转换子事件字段）、§7.3（会计配置表 accounting_event/sub_event）、
--       《逆向账务设计方案》§3.2（冲销事件三属性：基于原单冲销+正向事件引用+关联键映射）与 ADR-0006
-- 语义：会计事件为"目标记录+事件"处理单元的配置锚点——事件头的四个账务字段映射（入账日期/入账状态/
--       账务信息/单据编码）是来源视图列名（执行批据此读写目标记录）；子事件为行颗粒度映射
--       （主键/公司段/单据号/日期字段）。冲销事件（reverse_base_original=TRUE）不配置分类与分录规则，
--       正向事件引用必须存在且已冻结；关联键映射为 B 侧/ A 侧字段对（一期单列，如 B.order_no=A.biz_no）。
-- 与 PRD 的差异（概要设计最高权威）：① 子事件表体的"通用字段 VALUE1..n"泛型列被 ADR-0001 目标表
--       强类型模式推翻，不建——分录取值直接引用 v_tgt_* 视图列（03BE）；② PRD 的"冲销入账状态/
--       日期字段"两列被逆向账务 v2 收敛为三属性（B 表统一控制字段，入账日期字段=cancel_date 由事件头承载）。
-- 一期单组织口径：公司段（company_field）列保留、值可空（目标层无组织列，概要设计 §5.3 的"公司段完整"
--       校验在二期多组织启用后收紧），见 sub_event 注释。
-- 红线：冻结经 rule_release 快照（config_type='accounting_event'）三属性连同子事件内联（第 4 条）；
--       状态迁移前置状态 + row_version CAS（第 5 条）；解冻为原地 FROZEN→DRAFT（lead 2026-11-22 裁决，
--       与 event_source 先例一致）；本表无金额列。
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS，无 DROP；event_source_id 为绑定身份（一经创建不可变，
--       service 层拒绝修改）；event_source_id/forward_event_id 为跨行软引用（不加跨配置 FK），
--       存在性与冻结状态由应用层冻结前校验兜底；sub_event.accounting_event_id 为同模块强 FK
--       （事件删除时子事件级联语义由 service 控制：事件仅 DRAFT 且无子事件可删？一期从简：先删子事件再删事件）。
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

-- ========== 会计事件头 ==========
CREATE TABLE IF NOT EXISTS accounting_event (
    -- 会计事件主键（分类/分录规则/执行批按 event_id 引用）
    id                       BIGSERIAL PRIMARY KEY,
    -- 会计事件编码，全局唯一
    code                     VARCHAR(64)  NOT NULL,
    -- 会计事件名称
    name                     VARCHAR(128) NOT NULL,
    -- 描述（补充性说明）
    description              VARCHAR(512),
    -- 事件来源（一对一；绑定身份：一经创建不可变，软引用 rule.event_source）
    event_source_id          BIGINT       NOT NULL,
    -- 入账日期字段（来源视图列名，凭证会计日期取值来源，如 trans_date/cancel_date）
    accounting_date_field    VARCHAR(128) NOT NULL,
    -- 入账状态字段（来源视图列名，目标记录入账状态承载列，如 accounting_status）
    accounting_status_field  VARCHAR(128) NOT NULL,
    -- 账务信息字段（来源视图列名，凭证生成错误提示信息回写列，如 remark）
    remark_field             VARCHAR(128) NOT NULL,
    -- 单据编码字段（来源视图列名，凭证明细颗粒业务单据号，如 biz_no/cancel_biz_no）
    biz_no_field             VARCHAR(128) NOT NULL,
    -- 基于原单冲销：TRUE=冲销事件（逆向账务，不配置分类/分录规则）；FALSE=正向事件
    reverse_base_original    BOOLEAN      NOT NULL DEFAULT FALSE,
    -- 正向事件引用（reverse_base_original=TRUE 时必填，须存在且已冻结；软引用本表）
    forward_event_id         BIGINT,
    -- 关联键 B 侧字段（冲销事件自身来源视图列，如 order_no）
    reverse_key_b_field      VARCHAR(128),
    -- 关联键 A 侧字段（正向事件来源视图列，如 biz_no；与 B 侧类型相容）
    reverse_key_a_field      VARCHAR(128),
    -- 有效期统一 [effective_from, effective_to)，空失效日表示长期有效（账务红线第 7 条）
    effective_from           DATE         NOT NULL,
    effective_to             DATE,
    -- 配置状态（复用 rule 模块 ConfigStatus：DRAFT/FROZEN/DISABLED），FROZEN 语义为「已冻结」
    status                   VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    -- 创建幂等 ID（部分唯一索引兜底并发）
    request_id               VARCHAR(64),
    -- 乐观锁版本号（状态 CAS 用，见账务红线第 5 条）
    row_version              BIGINT       NOT NULL DEFAULT 0,
    created_at               TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_accounting_event_code ON accounting_event (code);
CREATE UNIQUE INDEX IF NOT EXISTS uk_accounting_event_request_id
    ON accounting_event (request_id) WHERE request_id IS NOT NULL;
-- 按来源查事件（一对一唯一性由应用层保存校验兜底：同一来源仅一个未停用事件——
-- expand-only 不加部分唯一索引避免历史停用版本冲突，应用层拒绝重复绑定）
CREATE INDEX IF NOT EXISTS idx_accounting_event_source ON accounting_event (event_source_id);
CREATE INDEX IF NOT EXISTS idx_accounting_event_forward ON accounting_event (forward_event_id);

COMMENT ON TABLE accounting_event IS '会计事件（P4-02）：目标记录+事件处理单元的配置锚点；冲销事件承载逆向账务（ADR-0006），冻结经 rule_release 快照（config_type=''accounting_event''）';
COMMENT ON COLUMN accounting_event.accounting_date_field IS '入账日期字段：凭证会计日期取值来源（来源视图列名）';
COMMENT ON COLUMN accounting_event.reverse_base_original IS '基于原单冲销：TRUE=冲销事件，不配置分类/分录规则，凭三属性执行复制取反';
COMMENT ON COLUMN accounting_event.reverse_key_b_field IS '关联键 B 侧字段（冲销事件来源视图列）；A 侧见 reverse_key_a_field';

-- ========== 子事件 ==========
CREATE TABLE IF NOT EXISTS sub_event (
    -- 子事件主键（会计分类按 sub_event_id 绑定，包 03；保存后绑定不可更改）
    id                   BIGSERIAL PRIMARY KEY,
    -- 所属会计事件
    accounting_event_id  BIGINT       NOT NULL REFERENCES accounting_event (id),
    -- 子事件名称（事件内唯一；命名便于识别，如 事件名称+符号组合）
    name                 VARCHAR(128) NOT NULL,
    -- 描述（补充性说明）
    description          VARCHAR(512),
    -- 入账基准表主键字段（来源视图列名，如 target_id；行追溯锚点）
    primary_key_field    VARCHAR(128) NOT NULL,
    -- 公司段字段（来源视图列名）。一期单组织：目标层无组织列，值可空、完整性校验不拦截；
    -- 二期多组织启用后收紧为必填（概要设计 §5.3「公司段完整」）
    company_field        VARCHAR(128),
    -- 单据号字段（来源视图列名；分录/查询按此字段对账到业务单据）
    biz_no_field         VARCHAR(128) NOT NULL,
    -- 日期字段（来源视图列名；子事件行级业务日期）
    date_field           VARCHAR(128) NOT NULL,
    -- 显示顺序：按 display_order 升序展示
    display_order        INTEGER      NOT NULL DEFAULT 0,
    -- 乐观锁版本号
    row_version          BIGINT       NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_sub_event_name ON sub_event (accounting_event_id, name);
CREATE INDEX IF NOT EXISTS idx_sub_event_event_id ON sub_event (accounting_event_id);

COMMENT ON TABLE sub_event IS '会计子事件（P4-02）：事件下行颗粒度字段映射（主键/公司段/单据号/日期），随事件整体冻结（事件级冻结产品抓手，概要设计 §5.2）';
