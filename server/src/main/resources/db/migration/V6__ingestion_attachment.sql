-- V5 数据接入与附件（P1-08-b/c）：ingestion 上游接收表 + 目标层最小演示表 + audit 附件元数据表
-- 依据：概要设计 §10.2（上游通用接口）、§8.2 幂等层级（source_record_key 唯一键兜底）、
--      §11.3（附件限制扩展名/MIME/大小，存私有桶，鉴权下载）、§7 目标表模式（target_record 统一控制字段）
-- 属主：ingestion_source_record/target_record 归 ingestion 模块；attachment 归 audit 模块（附件职责）
-- 红线：金额一律 NUMERIC(28,2)；expand-only，仅 CREATE ... IF NOT EXISTS，可重复执行

-- ========== ingestion：上游接收表（K1 Kafka 消费落库通道的接收层） ==========
-- at-least-once 消费 → 接口层校验/防重 → 唯一键兜底；重复投递不重复入库
CREATE TABLE IF NOT EXISTS ingestion_source_record (
    id                BIGSERIAL PRIMARY KEY,
    -- 上游系统标识，如 PAYMENT（§10.2 请求体 sourceSystem）
    source_system     VARCHAR(64)   NOT NULL,
    -- 接口编码，对应接口定义（本骨架以 topic/接口码演示）
    interface_code    VARCHAR(64)   NOT NULL,
    -- 上游业务单号（records[].bizNo）
    biz_no            VARCHAR(128)  NOT NULL,
    -- 防重唯一键：source_system + interface_code + biz_no 组合（数据库兜底，§8.2 业务记录幂等）
    source_record_key VARCHAR(320)  NOT NULL,
    -- 原始报文 JSONB（金额以十进制字符串保存，禁止浮点）
    payload           JSONB         NOT NULL,
    -- 接收状态：RECEIVED 已接收 / VALIDATED 已校验 / REJECTED 校验失败 / SYNCED 已同步目标层
    status            VARCHAR(16)   NOT NULL DEFAULT 'RECEIVED',
    -- 校验失败原因（§11.3：一次性返回完整不符合项）
    error_message     VARCHAR(1024),
    -- Kafka 消费元数据（at-least-once 语义定位：topic/partition/offset）
    kafka_topic       VARCHAR(128),
    kafka_partition   INTEGER,
    kafka_offset      BIGINT,
    received_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- 接口防重唯一键（§8.2：source_record_key 兜底重复投递不重复入库）
CREATE UNIQUE INDEX IF NOT EXISTS uk_ingestion_source_record_key
    ON ingestion_source_record (source_record_key);
-- 按接口 + 接收时间检索
CREATE INDEX IF NOT EXISTS idx_ingestion_source_record_iface
    ON ingestion_source_record (interface_code, received_at DESC);

-- ========== ingestion：目标层最小演示表（K1 落库终点，演示统一控制字段模式） ==========
-- 完整目标表模式（target_record + tgt_<business> + 视图）在 M3 数据引擎阶段扩展；
-- 本表仅演示：统一控制字段 + 来源追踪 + 防重唯一键，金额 NUMERIC(28,2)
CREATE TABLE IF NOT EXISTS target_record (
    id                BIGSERIAL PRIMARY KEY,
    -- 来源：对接 ingestion_source_record.source_record_key（血缘锚点）
    source_record_key VARCHAR(320)  NOT NULL,
    -- 目标业务类型（本骨架以接口码演示；正式版对应 tgt_<business> 业务表）
    target_type       VARCHAR(64)   NOT NULL,
    -- 业务单号与会计日期（§10.1：yyyy-MM-dd）
    biz_no            VARCHAR(128)  NOT NULL,
    trans_date        DATE          NOT NULL,
    -- 金额红线：一律 NUMERIC(28,2)，禁止浮点
    amount            NUMERIC(28,2) NOT NULL,
    direction         VARCHAR(16),
    -- 目标记录入账状态（§8.2 三态分离之一：accounting_status）
    accounting_status VARCHAR(24)   NOT NULL DEFAULT 'NEW',
    -- 乐观锁版本（状态 CAS 用）
    row_version       INTEGER       NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- 重复推送不生成重复目标事实（§8.2 业务记录幂等）
CREATE UNIQUE INDEX IF NOT EXISTS uk_target_record_source
    ON target_record (source_record_key);
CREATE INDEX IF NOT EXISTS idx_target_record_status
    ON target_record (accounting_status, trans_date);

-- ========== audit：附件元数据表（P1-08-b） ==========
-- 对象存 MinIO 私有桶 fmp-attachment；本表只存元数据，不存二进制
CREATE TABLE IF NOT EXISTS attachment (
    id            BIGSERIAL PRIMARY KEY,
    -- 业务归属：对象类型 + 对象 ID（如 voucher/123），一期不做强外键
    object_type   VARCHAR(64)   NOT NULL,
    object_id     VARCHAR(128)  NOT NULL,
    -- MinIO 定位：私有桶名 + 对象 key（UUID，防遍历与覆盖）
    bucket        VARCHAR(128)  NOT NULL,
    object_key    VARCHAR(256)  NOT NULL,
    -- 原始文件名（展示用；对象 key 不复用文件名防注入）
    file_name     VARCHAR(256)  NOT NULL,
    -- §11.3 校验落点：扩展名 / MIME / 大小
    extension     VARCHAR(16)   NOT NULL,
    content_type  VARCHAR(128)  NOT NULL,
    size_bytes    BIGINT        NOT NULL,
    -- 完整性校验（下载鉴权样本用，可选核对）
    sha256        VARCHAR(64),
    uploaded_by   VARCHAR(64),
    uploaded_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- 同一业务对象附件列表检索
CREATE INDEX IF NOT EXISTS idx_attachment_object
    ON attachment (object_type, object_id, uploaded_at DESC);
