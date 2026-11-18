-- V14 接入事实与目标层一次性重塑（P3-03 / issue #6，prefactor）
-- 依据：概要设计 §7.3（接口事实三表 ingest_request/interface_header/interface_line）、
--       §7.4（目标表实现 target_record + tgt_<business> + v_tgt_<business> 逻辑视图）、
--       §8.2（幂等层级：上游请求/业务记录）、§7.6（数据不变量：接口防重/目标防重/来源完整）
--
-- 一次性豁免（2026-11-14 用户裁决，方案 B）：仅本机或可重建演示环境、无共享/生产数据、
-- 无需旧应用兼容运行，允许对 V6 的 ingestion_source_record / target_record 做一次性重塑；
-- 豁免不扩展到其他表，本迁移之后的所有迁移仍须 expand-only、向后兼容。
--
-- 本迁移不修改 V6 文件与其 checksum：旧表整体重命名留档（legacy_*_v6，不删除数据），
-- 正式表全新建立。已执行 V6 的库走"重命名 + 存量搬迁"；全新库 V6 建表为空、搬迁零行——
-- 两种路径得到完全一致的正式结构（票验收项）。

-- ========== 1. V6 演示表留档（重命名，不删除数据） ==========
ALTER TABLE ingestion_source_record RENAME TO legacy_ingestion_source_record_v6;
ALTER INDEX uk_ingestion_source_record_key RENAME TO uk_legacy_ingestion_source_record_v6_key;
ALTER INDEX idx_ingestion_source_record_iface RENAME TO idx_legacy_ingestion_source_record_v6_iface;

ALTER TABLE target_record RENAME TO legacy_target_record_v6;
ALTER INDEX uk_target_record_source RENAME TO uk_legacy_target_record_v6_source;
ALTER INDEX idx_target_record_status RENAME TO idx_legacy_target_record_v6_status;

-- ========== 2. 接口事实三表（§7.3：原始报文、规范化值、验证状态、错误、Kafka 定位元数据） ==========

-- 2.1 请求表：一次上游投递（HTTPS 请求或 Kafka 消息）一行，请求级防重锚点（§8.2 上游请求）
CREATE TABLE IF NOT EXISTS ingest_request (
    id                BIGSERIAL PRIMARY KEY,
    -- 上游系统标识（§10.2 sourceSystem）
    source_system     VARCHAR(64)   NOT NULL,
    interface_code    VARCHAR(64)   NOT NULL,
    -- 请求级幂等键：HTTPS 为 Idempotency-Key 头（P3-04 接入）；
    -- Kafka 通道为合成定位键 KAFKA|topic|partition|offset（重复投递同 offset 即同键）；
    -- V6 搬迁行为 V6|MIGRATE|<source_record_key>（逐行唯一，供搬迁确定性关联）
    idempotency_key   VARCHAR(160),
    -- 请求报文哈希：sha256(jsonb 规范文本)。"同键同报文返回原结果、同键不同报文 409"（§8.2）；
    -- 迁移与运行时同源同表达式，重推比对一致
    payload_hash      VARCHAR(64)   NOT NULL,
    -- 原始请求报文（金额十进制字符串，禁止浮点）
    payload           JSONB         NOT NULL,
    -- 请求状态：RECEIVED 已接收 / VALIDATED 已校验 / REJECTED 校验失败 / SYNCED 已同步目标层
    status            VARCHAR(16)   NOT NULL DEFAULT 'RECEIVED',
    -- 校验失败原因（§11.3 一次性返回完整不符合项；结构化错误明细由 P3-05 接管）
    error_message     VARCHAR(1024),
    -- Kafka 消费定位元数据（at-least-once 定位；HTTPS 通道为空）
    kafka_topic       VARCHAR(128),
    kafka_partition   INTEGER,
    kafka_offset      BIGINT,
    received_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- 请求级防重（§8.2：source_system + interface + Idempotency-Key）；无键投递不约束
CREATE UNIQUE INDEX IF NOT EXISTS uk_ingest_request_idem
    ON ingest_request (source_system, interface_code, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_ingest_request_iface
    ON ingest_request (interface_code, received_at DESC);

-- 2.2 业务头表：请求内头信息一行（§10.2 头信息；一行请求一行头，P1 演示报文头信息与请求 1:1）
CREATE TABLE IF NOT EXISTS interface_header (
    id                BIGSERIAL PRIMARY KEY,
    request_id        BIGINT        NOT NULL REFERENCES ingest_request (id),
    interface_code    VARCHAR(64)   NOT NULL,
    source_system     VARCHAR(64)   NOT NULL,
    -- 头规范化值（键为接口定义头字段编码，P3-01 interface_field_def scope=HEADER）
    header_values     JSONB         NOT NULL DEFAULT '{}'::jsonb,
    status            VARCHAR(16)   NOT NULL DEFAULT 'RECEIVED',
    error_message     VARCHAR(1024),
    received_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_interface_header_request ON interface_header (request_id);

-- 2.3 记录行表：业务记录行（§10.2 records[] 元素），业务级防重锚点（§8.2 业务记录幂等）
CREATE TABLE IF NOT EXISTS interface_line (
    id                BIGSERIAL PRIMARY KEY,
    header_id         BIGINT        NOT NULL REFERENCES interface_header (id),
    interface_code    VARCHAR(64)   NOT NULL,
    line_no           INTEGER       NOT NULL DEFAULT 1,
    biz_no            VARCHAR(128),
    -- 业务唯一键（接口定义声明的业务唯一字段组合成 source_record_key，§7.6-7；
    -- 组合字段的可配置化由 P3-01 定义、P3-02 发布固化，本迁移先沿用 V6 组合）
    source_record_key VARCHAR(320)  NOT NULL,
    -- 行原始报文
    line_payload      JSONB         NOT NULL,
    -- 行规范化值（键为接口定义行字段编码，scope=LINE）
    line_values       JSONB         NOT NULL DEFAULT '{}'::jsonb,
    status            VARCHAR(16)   NOT NULL DEFAULT 'RECEIVED',
    error_message     VARCHAR(1024),
    received_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- 业务记录防重（§7.6-7 接口防重：interface + source_record_key 唯一）
CREATE UNIQUE INDEX IF NOT EXISTS uk_interface_line_source
    ON interface_line (interface_code, source_record_key);
-- §7.3 常用检索：(验证状态, 接收时间)
CREATE INDEX IF NOT EXISTS idx_interface_line_status
    ON interface_line (status, received_at DESC);

-- ========== 3. 目标层（§7.4：统一控制表 + 业务扩展表 + 逻辑视图） ==========

-- 3.1 统一控制表：控制字段统一，业务字段下沉 tgt_<business>（不使用 VALUEn 全字符串列）
CREATE TABLE IF NOT EXISTS target_record (
    id                BIGSERIAL PRIMARY KEY,
    -- 目标业务类型（对应 tgt_<business> 后缀，如 PAY_ORDER）
    target_type       VARCHAR(64)   NOT NULL,
    biz_no            VARCHAR(128)  NOT NULL,
    -- 会计日期（§7.4 控制字段；V6 的 trans_date 业务语义由 tgt_pay_order.trans_date 承接）
    accounting_date   DATE          NOT NULL,
    -- 目标记录入账状态（三态分离之一，§8.2；状态机见 ingestion README）
    accounting_status VARCHAR(24)   NOT NULL DEFAULT 'NEW',
    -- 冲销状态/日期（§7.4；红冲/回滚语义在 P4 账务处理域启用）
    reversal_status   VARCHAR(16),
    reversal_date     DATE,
    -- 当前错误摘要（§7.4：完整处理历史由逐条历史承接，remark 不承担历史保存职责）
    remark            VARCHAR(1024),
    -- 最近处理批次（P4 执行批启用）
    batch_id          BIGINT,
    -- 来源接口行（§7.6-5 来源完整：目标记录必须能追溯接口行）
    source_line_id    BIGINT        NOT NULL REFERENCES interface_line (id),
    -- 业务唯一键（与 interface_line.source_record_key 同源）
    source_record_key VARCHAR(320)  NOT NULL,
    -- 来源版本（§7.4：不同报文仅目标为 NEW 时按显式更正递增；1 为初版）
    source_version    INTEGER       NOT NULL DEFAULT 1,
    -- 来源报文哈希（与 ingest_request.payload_hash 同源同表达式）
    source_payload_hash VARCHAR(64) NOT NULL,
    row_version       INTEGER       NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- 目标防重（§7.6：重复推送不生成重复目标事实）
CREATE UNIQUE INDEX IF NOT EXISTS uk_target_record_source ON target_record (source_record_key);
-- 状态/日期检索（§7.3 常用查询）
CREATE INDEX IF NOT EXISTS idx_target_record_status ON target_record (accounting_status, accounting_date);
CREATE INDEX IF NOT EXISTS idx_target_record_batch ON target_record (batch_id) WHERE batch_id IS NOT NULL;

-- 3.2 业务扩展表：PAY_ORDER 强类型字段（§7.4；红线 1：金额 NUMERIC(28,2)、日期 DATE）
CREATE TABLE IF NOT EXISTS tgt_pay_order (
    -- 与 target_record 1:1（§7.4 target_id 一对一）
    target_id          BIGINT        PRIMARY KEY REFERENCES target_record (id),
    -- 业务日期
    trans_date         DATE          NOT NULL,
    -- 支付金额：NUMERIC(28,2)，禁止浮点
    amount             NUMERIC(28,2) NOT NULL,
    direction          VARCHAR(16)
);

-- 3.3 逻辑视图：暴露控制 + 业务字段，供事件来源、条件组与页面选择（§7.4）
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
       tpo.direction
FROM target_record tr
JOIN tgt_pay_order tpo ON tpo.target_id = tr.id;

-- 3.4 规则字段元数据注册（票验收项：注册规则字段元数据）。
--     filter_field_meta 为规则模块字段白名单（V11），业务字段 amount/trans_date/direction/biz_no
--     V11 已预置；此处补齐 v_tgt_pay_order 暴露的控制字段。
INSERT INTO filter_field_meta (field_name, field_type, description) VALUES
    ('accounting_date',   'DATE', '会计日期（目标记录控制字段，v_tgt_pay_order）'),
    ('accounting_status', 'CHAR',  '会计状态（NEW/NO_POSTING/GENERATED/GENERATED_ERROR/REV_GENERATED，v_tgt_pay_order）')
ON CONFLICT (field_name) DO NOTHING;

-- ========== 4. V6 存量数据搬迁（已执行 V6 的库有数据则搬迁；全新库 legacy 表为空、零行） ==========

-- 4.1 每条 V6 接收记录 → 一行请求（Kafka 定位元数据保留；幂等键取 V6|MIGRATE|<source_record_key>，
--     逐行唯一，后续头/行搬迁据此确定性关联，不依赖 payload+received_at 组合）
INSERT INTO ingest_request (source_system, interface_code, idempotency_key, payload_hash, payload,
                            status, error_message, kafka_topic, kafka_partition, kafka_offset, received_at)
SELECT l.source_system, l.interface_code, 'V6|MIGRATE|' || l.source_record_key,
       encode(sha256(convert_to(l.payload::text, 'UTF8')), 'hex'),
       l.payload, l.status, l.error_message,
       l.kafka_topic, l.kafka_partition, l.kafka_offset, l.received_at
FROM legacy_ingestion_source_record_v6 l;

-- 4.2 每条 V6 接收记录 → 一行业务头（头规范化值 = 信封字段 sourceSystem/interfaceCode）
INSERT INTO interface_header (request_id, interface_code, source_system, header_values, status, error_message, received_at)
SELECT r.id, l.interface_code, l.source_system,
       jsonb_build_object('sourceSystem', l.source_system, 'interfaceCode', l.interface_code),
       l.status, l.error_message, l.received_at
FROM legacy_ingestion_source_record_v6 l
JOIN ingest_request r ON r.idempotency_key = 'V6|MIGRATE|' || l.source_record_key;

-- 4.3 每条 V6 接收记录 → 一行记录行（行原始报文 = 原报文；行规范化值 = 报文剔除信封字段）
INSERT INTO interface_line (header_id, interface_code, line_no, biz_no, source_record_key,
                            line_payload, line_values, status, error_message, received_at)
SELECT h.id, l.interface_code, 1, l.biz_no, l.source_record_key,
       l.payload,
       l.payload - 'sourceSystem' - 'interfaceCode',
       l.status, l.error_message, l.received_at
FROM legacy_ingestion_source_record_v6 l
JOIN ingest_request r ON r.idempotency_key = 'V6|MIGRATE|' || l.source_record_key
JOIN interface_header h ON h.request_id = r.id;

-- 4.4 每条 V6 目标记录 → 一行正式目标（控制字段重建；金额/方向/业务日期随 4.5 下沉 tgt_pay_order）
INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status, source_line_id,
                           source_record_key, source_version, source_payload_hash, row_version,
                           created_at, updated_at)
SELECT lt.target_type, lt.biz_no, lt.trans_date, lt.accounting_status, il.id,
       lt.source_record_key, 1, ir.payload_hash, lt.row_version,
       lt.created_at, lt.updated_at
FROM legacy_target_record_v6 lt
JOIN interface_line il ON il.source_record_key = lt.source_record_key
JOIN interface_header h ON h.id = il.header_id
JOIN ingest_request ir ON ir.id = h.request_id;

-- 4.5 业务字段随行：V6 目标记录 trans_date/amount/direction → tgt_pay_order
INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction)
SELECT tr.id, lt.trans_date, lt.amount, lt.direction
FROM legacy_target_record_v6 lt
JOIN target_record tr ON tr.source_record_key = lt.source_record_key;
