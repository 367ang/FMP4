package com.fmp.accounting.ingestion.domain;

import java.time.OffsetDateTime;

/**
 * 上游接收记录（ingestion 接收层，K1 通道落库实体）。
 *
 * <p>对应表 {@code ingestion_source_record}；防重由 {@code source_record_key} 唯一键兜底
 * （概要设计 §8.2 业务记录幂等）。
 */
public class IngestionSourceRecord {

    /** 接收状态枚举 */
    public enum Status {RECEIVED, VALIDATED, REJECTED, SYNCED}

    private Long id;
    private String sourceSystem;
    private String interfaceCode;
    private String bizNo;
    private String sourceRecordKey;
    /** 原始报文 JSON 文本（金额以十进制字符串传输，禁止浮点） */
    private String payload;
    private String status;
    private String errorMessage;
    private String kafkaTopic;
    private Integer kafkaPartition;
    private Long kafkaOffset;
    private OffsetDateTime receivedAt;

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

    public String getBizNo() {
        return bizNo;
    }

    public void setBizNo(String bizNo) {
        this.bizNo = bizNo;
    }

    public String getSourceRecordKey() {
        return sourceRecordKey;
    }

    public void setSourceRecordKey(String sourceRecordKey) {
        this.sourceRecordKey = sourceRecordKey;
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

    public void setReceivedAt(OffsetDateTime receivedAt) {
        this.receivedAt = receivedAt;
    }

    /** 组防重唯一键：source_system + interface_code + biz_no（§8.2） */
    public static String buildSourceRecordKey(String sourceSystem, String interfaceCode, String bizNo) {
        return sourceSystem + "|" + interfaceCode + "|" + bizNo;
    }
}
