package com.fmp.accounting.ingestion.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 目标层 · 统一控制记录（对应表 {@code target_record}，概要设计 §7.4）。
 *
 * <p>控制字段统一，业务字段下沉 {@code tgt_<business>}（本票交付 {@code tgt_pay_order}），
 * 规则与页面经 {@code v_tgt_<business>} 逻辑视图选字段。
 *
 * <p>红线：{@code accounting_status} 为三态分离之一（§8.2，与凭证复核/生效状态不得混用）；
 * 来源完整（§7.6-5）：{@code source_line_id} 必须能追溯接口行；
 * 同一业务键、同一报文哈希的重推返回原结果，不同报文仅目标为 NEW 时按显式更正
 * 递增 {@code source_version}（§7.4，防覆盖语义由 P3-08 完整实现）。
 */
public class TargetRecord {

    private Long id;
    private String targetType;
    private String bizNo;
    /** 会计日期（控制字段；业务日期在 tgt_<business> 上，如 tgt_pay_order.trans_date） */
    private LocalDate accountingDate;
    /** 目标记录入账状态：NEW / NO_POSTING / GENERATED / GENERATED_ERROR / REV_GENERATED … */
    private String accountingStatus;
    private String reversalStatus;
    private LocalDate reversalDate;
    /** 当前错误摘要（完整处理历史由逐条历史承接） */
    private String remark;
    private Long batchId;
    /** 来源接口行 ID（§7.6-5 来源完整） */
    private Long sourceLineId;
    private String sourceRecordKey;
    /** 来源版本：1 为初版，显式更正递增（§7.4） */
    private Integer sourceVersion;
    /** 来源报文哈希（与 ingest_request.payload_hash 同源同表达式） */
    private String sourcePayloadHash;
    private Integer rowVersion;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTargetType() {
        return targetType;
    }

    public void setTargetType(String targetType) {
        this.targetType = targetType;
    }

    public String getBizNo() {
        return bizNo;
    }

    public void setBizNo(String bizNo) {
        this.bizNo = bizNo;
    }

    public LocalDate getAccountingDate() {
        return accountingDate;
    }

    public void setAccountingDate(LocalDate accountingDate) {
        this.accountingDate = accountingDate;
    }

    public String getAccountingStatus() {
        return accountingStatus;
    }

    public void setAccountingStatus(String accountingStatus) {
        this.accountingStatus = accountingStatus;
    }

    public String getReversalStatus() {
        return reversalStatus;
    }

    public void setReversalStatus(String reversalStatus) {
        this.reversalStatus = reversalStatus;
    }

    public LocalDate getReversalDate() {
        return reversalDate;
    }

    public void setReversalDate(LocalDate reversalDate) {
        this.reversalDate = reversalDate;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public Long getBatchId() {
        return batchId;
    }

    public void setBatchId(Long batchId) {
        this.batchId = batchId;
    }

    public Long getSourceLineId() {
        return sourceLineId;
    }

    public void setSourceLineId(Long sourceLineId) {
        this.sourceLineId = sourceLineId;
    }

    public String getSourceRecordKey() {
        return sourceRecordKey;
    }

    public void setSourceRecordKey(String sourceRecordKey) {
        this.sourceRecordKey = sourceRecordKey;
    }

    public Integer getSourceVersion() {
        return sourceVersion;
    }

    public void setSourceVersion(Integer sourceVersion) {
        this.sourceVersion = sourceVersion;
    }

    public String getSourcePayloadHash() {
        return sourcePayloadHash;
    }

    public void setSourcePayloadHash(String sourcePayloadHash) {
        this.sourcePayloadHash = sourcePayloadHash;
    }

    public Integer getRowVersion() {
        return rowVersion;
    }

    public void setRowVersion(Integer rowVersion) {
        this.rowVersion = rowVersion;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
