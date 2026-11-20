package com.fmp.accounting.ingestion.domain;

/**
 * 目标处理历史（对应表 {@code target_record_history}，概要设计 §7.4：每次处理历史保存
 * 实际输入版本和哈希）。append-only：同步链首次写入目标（INSERT）与更正链（CORRECTION）
 * 各记一行，不提供更新/删除；{@code target_record.remark} 维持「当前错误摘要」语义不变。
 */
public class TargetRecordHistory {

    private Long id;
    /** 目标记录 ID */
    private Long targetRecordId;
    /** 本次操作后的来源版本（INSERT 为初版 1，CORRECTION 为递增后的版本） */
    private Integer sourceVersion;
    /** 操作类型：INSERT / CORRECTION */
    private String operation;
    /** 本次输入行哈希（库端表达式与 interface_line.payload_hash 同源） */
    private String inputLineHash;
    /** 本次执行使用的数据规则发布版本（rule_release 不可变快照） */
    private Long ruleReleaseId;
    /** 本次执行使用的数据规则 ID（更正链按 INSERT 记录反查首次写入规则） */
    private Long dataRuleId;
    /** 操作人（同步链缺省 system；更正链为当前会话用户） */
    private String operator;
    private java.time.OffsetDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTargetRecordId() {
        return targetRecordId;
    }

    public void setTargetRecordId(Long targetRecordId) {
        this.targetRecordId = targetRecordId;
    }

    public Integer getSourceVersion() {
        return sourceVersion;
    }

    public void setSourceVersion(Integer sourceVersion) {
        this.sourceVersion = sourceVersion;
    }

    public String getOperation() {
        return operation;
    }

    public void setOperation(String operation) {
        this.operation = operation;
    }

    public String getInputLineHash() {
        return inputLineHash;
    }

    public void setInputLineHash(String inputLineHash) {
        this.inputLineHash = inputLineHash;
    }

    public Long getRuleReleaseId() {
        return ruleReleaseId;
    }

    public void setRuleReleaseId(Long ruleReleaseId) {
        this.ruleReleaseId = ruleReleaseId;
    }

    public Long getDataRuleId() {
        return dataRuleId;
    }

    public void setDataRuleId(Long dataRuleId) {
        this.dataRuleId = dataRuleId;
    }

    public String getOperator() {
        return operator;
    }

    public void setOperator(String operator) {
        this.operator = operator;
    }

    public java.time.OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(java.time.OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
