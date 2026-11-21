-- V23 会计事件来源 event_source（P4-01BE / issue 01：事件来源配置域后端）
-- 依据：概要设计 §5.1（事件来源→会计事件）、§5.3（事件与来源一对一、冻结前校验）、
--       §5.4（两模式：目标表 + 受限 SQL 视图；安全框架 8 项）、§7.3（会计配置表 event_source）
-- 语义：模式一 TARGET_TABLE——绑定单张 v_tgt_<business> 逻辑视图 + 单一可选筛选条件
--       （filter_group_id 软引用 rule.filter_group，空 = 全部记录），筛选经既有 FilterEvaluator
--       结构化 AST 解释，不另写条件解释器；模式二 SQL_VIEW——以某目标表为基准表，
--       受限 SQL 关联其他目标表视图，账务基于视图行创建、状态/remark 回写仍回基准目标表；
--       视图必须携带基准表主键（target_id）且 1:1 不扇出，由冻结前校验拦截（安全框架 + EventSourceSqlService）。
-- 逆向账务不通过来源条件表达，由冲销事件承载（包 02/10，概要设计 §6.5）。
-- 红线：发布快照不可变（第 4 条）——冻结经 rule 模块 ReleaseSnapshotService 写 rule_release
--       （config_type='event_source'），模式二 SQL 文本与 SHA-256 哈希内联快照 content_json；
--       状态迁移使用前置状态 + row_version 条件更新（第 5 条）；解冻为原地 FROZEN→DRAFT 状态 CAS
--       （lead 2026-11-22 裁决，与 P2 filter_group/mapping_def、P3 interface_def 先例一致）；
--       本表无金额列；确定性（第 8 条）——受限 SQL 禁止 now()/随机数等时间函数（SqlGuard 函数白名单）。
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS，无 DROP；
--       source_mode/base_view 为绑定身份（一经创建不可变，service 层拒绝修改）；
--       target_type 值域（一期仅 'PAY_ORDER'）由应用层校验兜底，不加 CHECK——便于后续目标类型
--       扩展免改约束（expand-only，参照 V18 data_rule 先例）；
--       filter_group_id 为跨表软引用（不加 FK）：存在性由应用层保存校验 + 冻结前校验兜底，
--       跨模块删除语义不与引用方耦合（参照 data_rule.filter_group_id 先例）
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

CREATE TABLE IF NOT EXISTS event_source (
    -- 事件来源主键（会计事件按 event_source_id 一对一引用，包 02）
    id              BIGSERIAL PRIMARY KEY,
    -- 事件来源编码，全局唯一
    code            VARCHAR(64)  NOT NULL,
    -- 事件来源名称
    name            VARCHAR(128) NOT NULL,
    -- 描述（补充性说明）
    description     VARCHAR(512),
    -- 来源模式：TARGET_TABLE 目标表模式（模式一）/ SQL_VIEW 受限 SQL 视图模式（模式二，§5.4）
    source_mode     VARCHAR(16)  NOT NULL
                    CONSTRAINT chk_event_source_mode
                        CHECK (source_mode IN ('TARGET_TABLE', 'SQL_VIEW')),
    -- 基准目标业务类型（一期仅 'PAY_ORDER'，应用层校验兜底；模式一回写该目标表，模式二回写基准目标表）
    target_type     VARCHAR(64)  NOT NULL,
    -- 绑定的逻辑视图名（模式一 = 唯一数据视图；模式二 = 基准视图；绑定身份：一经创建不可变）。
    -- 模式二语义：受限 SQL 的数据范围锚定该基准视图，账务基于查询行创建、回写回基准目标表
    base_view       VARCHAR(128) NOT NULL,
    -- 模式一可选筛选条件（软引用 rule.filter_group，空 = 该目标表全部记录；模式二恒空——
    -- 模式二的范围界定由受限 SQL 自身承担）
    filter_group_id BIGINT,
    -- 模式二受限 SQL 文本（单条 SELECT；模式一恒空）。运行安全由安全框架 8 项保障（§5.4）：
    -- SqlGuard 静态校验 + 只读账号 + 绑定变量 + 语句超时 + 扫描/返回上限 + 危险函数拦截 +
    -- 保存前 EXPLAIN + 样本预览只读事务
    custom_sql      TEXT,
    -- 配置状态（复用 rule 模块 ConfigStatus：DRAFT/FROZEN/DISABLED），FROZEN 语义为「已冻结」
    status          VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    -- 创建幂等 ID（部分唯一索引兜底并发）
    request_id      VARCHAR(64),
    -- 乐观锁版本号（状态 CAS 用，见账务红线第 5 条）
    row_version     BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 事件来源编码全局唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_event_source_code ON event_source (code);
-- 创建幂等：同一 requestId 只允许一条（可空列部分唯一索引，与 V15 interface_def 同款）
CREATE UNIQUE INDEX IF NOT EXISTS uk_event_source_request_id
    ON event_source (request_id) WHERE request_id IS NOT NULL;
-- 按目标类型查来源（会计事件引用/冻结校验回查）
CREATE INDEX IF NOT EXISTS idx_event_source_target_type ON event_source (target_type);

COMMENT ON TABLE event_source IS '会计事件来源（P4-01）：模式一目标表/模式二受限 SQL 视图，冻结经 rule_release 快照固化（config_type=''event_source''）';
COMMENT ON COLUMN event_source.source_mode IS '来源模式：TARGET_TABLE 目标表（模式一）/ SQL_VIEW 受限 SQL 视图（模式二），绑定身份一经创建不可变';
COMMENT ON COLUMN event_source.base_view IS '绑定的 v_tgt_* 逻辑视图（模式一唯一数据视图；模式二基准视图）';
COMMENT ON COLUMN event_source.custom_sql IS '模式二受限 SQL（单条 SELECT），冻结时连同 SHA-256 哈希内联 rule_release 快照';
