package com.fmp.accounting.audit.domain;

import java.time.Instant;

/**
 * 审计日志实体。对应表 {@code audit_log}（V2__audit_log.sql）。
 *
 * <p>追加式事实：只允许 insert，不提供 update/delete。前后值保存 JSONB 文本，
 * 金额字段以十进制字符串表示，禁止 double。
 *
 * <p>实现说明：使用普通类而非 record，是因为 MyBatis 的
 * {@code useGeneratedKeys keyProperty="id"} 需要 setter 回填主键。
 */
public class AuditLog {

    private Long id;
    private String operator;
    private AuditAction action;
    private String objectType;
    private String objectId;
    private String beforeValue;
    private String afterValue;
    private String requestId;
    private String batchId;
    private AuditResult result;
    private String failReason;
    private Instant createdAt;

    /** 操作结果 */
    public enum AuditResult {
        SUCCESS,
        FAIL
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getOperator() {
        return operator;
    }

    public void setOperator(String operator) {
        this.operator = operator;
    }

    public AuditAction getAction() {
        return action;
    }

    public void setAction(AuditAction action) {
        this.action = action;
    }

    public String getObjectType() {
        return objectType;
    }

    public void setObjectType(String objectType) {
        this.objectType = objectType;
    }

    public String getObjectId() {
        return objectId;
    }

    public void setObjectId(String objectId) {
        this.objectId = objectId;
    }

    public String getBeforeValue() {
        return beforeValue;
    }

    public void setBeforeValue(String beforeValue) {
        this.beforeValue = beforeValue;
    }

    public String getAfterValue() {
        return afterValue;
    }

    public void setAfterValue(String afterValue) {
        this.afterValue = afterValue;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getBatchId() {
        return batchId;
    }

    public void setBatchId(String batchId) {
        this.batchId = batchId;
    }

    public AuditResult getResult() {
        return result;
    }

    public void setResult(AuditResult result) {
        this.result = result;
    }

    public String getFailReason() {
        return failReason;
    }

    public void setFailReason(String failReason) {
        this.failReason = failReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
