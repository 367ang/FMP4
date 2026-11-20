package com.fmp.accounting.ingestion.domain;

import java.time.OffsetDateTime;

/**
 * 接入事实 · 请求（对应表 {@code ingest_request}，概要设计 §7.3/§8.2）。
 *
 * <p>一次上游投递（HTTPS 请求或 Kafka 消息）一行，请求级防重锚点：
 * {@code (source_system, interface_code, idempotency_key)} 部分唯一索引兜底
 * （§8.2 上游请求幂等：同键同报文返回原结果，同键不同报文 409）。
 */
public class IngestRequest {

    /** 请求/头/行共用的验证状态：RECEIVED 已接收 / VALIDATED 已校验 / REJECTED 校验失败 / SYNCED 已同步目标层 */
    public enum Status {RECEIVED, VALIDATED, REJECTED, SYNCED}

    private Long id;
    private String sourceSystem;
    private String interfaceCode;
    /** 请求级幂等键：HTTPS 为 Idempotency-Key 头；Kafka 为合成定位键 */
    private String idempotencyKey;
    /** 请求报文哈希：sha256(jsonb 规范文本)，由 SQL 表达式计算（与迁移同源） */
    private String payloadHash;
    /** 原始请求报文 JSON 文本（金额十进制字符串，禁止浮点） */
    private String payload;
    private String status;
    private String errorMessage;
    /** 链路标识（V17：TraceContext.traceId，批次查询响应透出；Kafka 链与历史行为空） */
    private String traceId;
    private String kafkaTopic;
    private Integer kafkaPartition;
    private Long kafkaOffset;
    private OffsetDateTime receivedAt;

    /** 首次同步固定的规则版本集合 JSON 文本（V21，[{"dataRuleId":..,"releaseId":..},..]；红线 4 重试沿用原版本） */
    private String syncReleaseIds;

    /** 批次落库行数（P3-W4-09 批次列表标量子查询的瞬态承载字段，非表列） */
    private long lineCount;

    /** Kafka 通道合成请求级幂等键：一条消息一个定位（同 offset 重复投递即同键，请求级防重兜底） */
    public static String kafkaIdempotencyKey(String topic, int partition, long offset) {
        return "KAFKA|" + topic + "|" + partition + "|" + offset;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getSourceSystem() {
        return sourceSystem;
    }

    public void setSourceSystem(String sourceSystem) {
        this.sourceSystem = sourceSystem;
    }

    public String getInterfaceCode() {
        return interfaceCode;
    }

    public void setInterfaceCode(String interfaceCode) {
        this.interfaceCode = interfaceCode;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getPayloadHash() {
        return payloadHash;
    }

    public void setPayloadHash(String payloadHash) {
        this.payloadHash = payloadHash;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public String getKafkaTopic() {
        return kafkaTopic;
    }

    public void setKafkaTopic(String kafkaTopic) {
        this.kafkaTopic = kafkaTopic;
    }

    public Integer getKafkaPartition() {
        return kafkaPartition;
    }

    public void setKafkaPartition(Integer kafkaPartition) {
        this.kafkaPartition = kafkaPartition;
    }

    public Long getKafkaOffset() {
        return kafkaOffset;
    }

    public void setKafkaOffset(Long kafkaOffset) {
        this.kafkaOffset = kafkaOffset;
    }

    public OffsetDateTime getReceivedAt() {
        return receivedAt;
    }

    public String getSyncReleaseIds() {
        return syncReleaseIds;
    }

    public void setSyncReleaseIds(String syncReleaseIds) {
        this.syncReleaseIds = syncReleaseIds;
    }

    /** 批次落库行数（列表展示瞬态字段，非表列） */
    public long getLineCount() {
        return lineCount;
    }

    public void setLineCount(long lineCount) {
        this.lineCount = lineCount;
    }

    public void setReceivedAt(OffsetDateTime receivedAt) {
        this.receivedAt = receivedAt;
    }
}
