-- V19 来源版本与防覆盖（P3-W4-08 / issue #12：行级报文哈希 + 目标处理历史）
-- 依据：概要设计 §7.4（同一业务键同哈希重推返回原结果；不同报文仅 NEW 时显式更正递增
--       source_version；每次处理历史保存实际输入版本和哈希，remark 只展示当前错误摘要）、
--       §8.2（幂等层级：业务记录层「重复推送不生成重复接口/目标事实」）
-- 语义：1) interface_line 增行级报文哈希 payload_hash——库端表达式统一计算
--       （encode(sha256(convert_to(line_payload::jsonb::text,'UTF8')),'hex')，与 V14
--       ingest_request.payload_hash 同源同表达式：先入 jsonb 规范化再哈希，重推报文键序
--       差异不影响判定，避免应用端 JSON 字符串与 jsonb 规范文本字节不一致）；
--       同业务键重推时行级哈希比对区分「同哈希幂等重放」与「报文不同须显式更正」两类重复。
--       2) 新表 target_record_history（目标处理历史，append-only）：每次实际写入目标
--       （同步链首次 INSERT / 更正链 CORRECTION）一行，保存操作后的 source_version、
--       本次输入行哈希与执行使用的数据规则发布版本——历史职责由本表承接，
--       target_record.remark 维持「当前错误摘要」语义不变（§7.4）。
--       P4 回滚/已入账覆盖护栏为应用层状态门控（更正端点前置校验），本迁移不加约束。
-- 红线：发布快照不可变（第 4 条）——历史行记录的 rule_release_id 指向不可变 rule_release 快照；
--       历史表 append-only，不提供更新/删除语句
-- 约束：expand-only，仅 ADD COLUMN IF NOT EXISTS / CREATE TABLE IF NOT EXISTS / CREATE INDEX，
--       无 DROP/改列；现有列不动（ingest_request/interface_header/line 的既有语义不变）
-- 幂等：ADD COLUMN IF NOT EXISTS + WHERE payload_hash IS NULL 回填 + IF NOT EXISTS 建表建索引，
--       可重复执行

-- ========== 1. interface_line 行级报文哈希 ==========
ALTER TABLE interface_line
    ADD COLUMN IF NOT EXISTS payload_hash VARCHAR(64);

COMMENT ON COLUMN interface_line.payload_hash IS
    '行级报文哈希：sha256(jsonb 规范文本)（库端表达式与 V14 ingest_request.payload_hash 同源）；
     同业务键重推时与既有行比对区分同哈希幂等/报文不同须显式更正';

-- 历史行回填（运行时由 insert SQL 统一写入）：WHERE 精确限定未回填行，可重复执行
UPDATE interface_line
SET payload_hash = encode(sha256(convert_to(line_payload::text, 'UTF8')), 'hex')
WHERE payload_hash IS NULL;

-- ========== 2. 目标处理历史（append-only，§7.4 每次处理历史保存实际输入版本和哈希） ==========
CREATE TABLE IF NOT EXISTS target_record_history (
    id                BIGSERIAL PRIMARY KEY,
    -- 目标记录（来源完整：历史挂目标，目标删除受 FK 保护不被历史悬空）
    target_record_id  BIGINT       NOT NULL REFERENCES target_record (id),
    -- 本次操作后的来源版本（INSERT 为初版 1，CORRECTION 为递增后的版本）
    source_version    INTEGER      NOT NULL,
    -- 操作类型：INSERT 同步链首次写入 / CORRECTION 显式更正
    operation         VARCHAR(16)  NOT NULL,
    -- 本次输入行哈希（库端表达式与 interface_line.payload_hash 同源同表达式，
    -- 从本次实际输入行报文计算；历史行不可变）
    input_line_hash   VARCHAR(64)  NOT NULL,
    -- 本次执行使用的数据规则发布版本（rule_release 不可变快照，账务红线第 4 条版本固定）
    rule_release_id   BIGINT       NOT NULL,
    -- 本次执行使用的数据规则 ID（历史行内联规则身份：更正链按 operation=INSERT 记录
    -- 反查首次写入目标的规则时不经 rule_release 二次跳转；与 release_id 各记各的）
    data_rule_id      BIGINT       NOT NULL,
    -- 操作人（同步链无用户上下文取缺省 system；更正链为当前会话用户）
    operator          VARCHAR(64)  NOT NULL DEFAULT 'system',
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 目标处理历史检索（穿透展示按时间线；票 09 目标穿透读取）
CREATE INDEX IF NOT EXISTS idx_target_record_history_target
    ON target_record_history (target_record_id, created_at);
-- 按版本检索（来源版本/哈希追踪）
CREATE INDEX IF NOT EXISTS idx_target_record_history_version
    ON target_record_history (target_record_id, source_version);
