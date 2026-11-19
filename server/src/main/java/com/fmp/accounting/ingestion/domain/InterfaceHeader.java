package com.fmp.accounting.ingestion.domain;

import java.time.OffsetDateTime;

/**
 * 接入事实 · 业务头（对应表 {@code interface_header}，概要设计 §7.3/§10.2）。
 *
 * <p>一行请求一行头；头规范化值以接口定义头字段编码为键（P3-01 interface_field_def scope=HEADER）。
 * 验证状态复用 {@link IngestRequest.Status}。
 */
public class InterfaceHeader {

    private Long id;
    private Long requestId;
    private String interfaceCode;
    private String sourceSystem;
    /** 头规范化值 JSON 文本 */
    private String headerValues;
    private String status;
    private String errorMessage;
    /** 头验证结构化错误明细 JSON 文本（V17：fieldCode/rule/message/recordIndex/fieldPath 数组；仅 REJECTED 非空） */
    private String errorDetails;
    private OffsetDateTime receivedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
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

    public String getSourceSystem() {
        return sourceSystem;
    }

    public void setSourceSystem(String sourceSystem) {
        this.sourceSystem = sourceSystem;
    }

    public String getHeaderValues() {
        return headerValues;
    }

    public void setHeaderValues(String headerValues) {
        this.headerValues = headerValues;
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
