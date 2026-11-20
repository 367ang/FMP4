package com.fmp.accounting.ingestion.domain;

import java.time.OffsetDateTime;

/**
 * 接入事实 · 记录行（对应表 {@code interface_line}，概要设计 §7.3/§7.6-7）。
 *
 * <p>业务级防重锚点：{@code (interface_code, source_record_key)} 唯一
 * （§8.2 业务记录幂等：重复推送不生成重复接口/目标事实）。
 * source_record_key 由接口定义声明的业务唯一字段组合而成（P3-01 定义、P3-02 发布固化）。
 */
public class InterfaceLine {

    private Long id;
    private Long headerId;
    /** 所属批次 ID（= interface_header.request_id；仅 /interface-lines 分页查询 JOIN 填充，其余查询为 null） */
    private Long requestId;
    private String interfaceCode;
    private Integer lineNo;
    private String bizNo;
    private String sourceRecordKey;
    /** 行原始报文 JSON 文本 */
    private String linePayload;
    /** 行规范化值 JSON 文本（键为接口定义行字段编码） */
    private String lineValues;
    /** 行级报文哈希（V19：库端 sha256(jsonb 规范文本)，同业务键重推幂等/显式更正判定依据） */
    private String payloadHash;
    private String status;
    private String errorMessage;
    /** 行验证结构化错误明细 JSON 文本（V17：fieldCode/rule/message/recordIndex/fieldPath 数组；仅 REJECTED 非空） */
    private String errorDetails;
    private OffsetDateTime receivedAt;

    /**
     * 组业务唯一键：source_system + interface_code + biz_no（§8.2）。
     * P1 演示组合；可配置组合字段由 P3-01/P3-02 的接口定义接管。
     */
    public static String buildSourceRecordKey(String sourceSystem, String interfaceCode, String bizNo) {
        return sourceSystem + "|" + interfaceCode + "|" + bizNo;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getHeaderId() {
        return headerId;
    }

    public void setHeaderId(Long headerId) {
        this.headerId = headerId;
    }

    public Long getRequestId() {
        return requestId;
    }

    public void setRequestId(Long requestId) {
        this.requestId = requestId;
    }

    public String getInterfaceCode() {
        return interfaceCode;
    }

    public void setInterfaceCode(String interfaceCode) {
        this.interfaceCode = interfaceCode;
    }

    public Integer getLineNo() {
        return lineNo;
    }

    public void setLineNo(Integer lineNo) {
        this.lineNo = lineNo;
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

    public String getLinePayload() {
        return linePayload;
    }

    public void setLinePayload(String linePayload) {
        this.linePayload = linePayload;
    }

    public String getLineValues() {
        return lineValues;
    }

    public void setLineValues(String lineValues) {
        this.lineValues = lineValues;
    }

    public String getPayloadHash() {
        return payloadHash;
    }

    public void setPayloadHash(String payloadHash) {
        this.payloadHash = payloadHash;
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

    public String getErrorDetails() {
        return errorDetails;
    }

    public void setErrorDetails(String errorDetails) {
        this.errorDetails = errorDetails;
    }

    public OffsetDateTime getReceivedAt() {
        return receivedAt;
    }

    public void setReceivedAt(OffsetDateTime receivedAt) {
        this.receivedAt = receivedAt;
    }
}
