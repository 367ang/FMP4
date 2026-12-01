package com.fmp.accounting.reporting.infra;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 对账凭证行（只读 SQL 结果，工单 12）：锚点相关凭证头（voucher）——正向凭证按
 * {@code target_record_id} 直连；冲销凭证（数据驱动）经 {@code reversal_of_voucher_id}
 * 归集到正向记录；手工凭证（MANUAL，无目标记录）由独立查询取回归「财务自录」来源域。
 */
public class ReconciliationVoucherRow {

    private long voucherId;
    private String voucherNo;
    private LocalDate accountingDate;
    private String sourceType;
    private String entryKind;
    private Long reversalOfVoucherId;
    private String effectiveStatus;
    private String reviewStatus;
    private String createdBy;
    private Long ruleReleaseId;
    private Long targetRecordId;

    public long getVoucherId() {
        return voucherId;
    }

    public void setVoucherId(long voucherId) {
        this.voucherId = voucherId;
    }

    public String getVoucherNo() {
        return voucherNo;
    }

    public void setVoucherNo(String voucherNo) {
        this.voucherNo = voucherNo;
    }

    public LocalDate getAccountingDate() {
        return accountingDate;
    }

    public void setAccountingDate(LocalDate accountingDate) {
        this.accountingDate = accountingDate;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public String getEntryKind() {
        return entryKind;
    }

    public void setEntryKind(String entryKind) {
        this.entryKind = entryKind;
    }

    public Long getReversalOfVoucherId() {
        return reversalOfVoucherId;
    }

    public void setReversalOfVoucherId(Long reversalOfVoucherId) {
        this.reversalOfVoucherId = reversalOfVoucherId;
    }

    public String getEffectiveStatus() {
        return effectiveStatus;
    }

    public void setEffectiveStatus(String effectiveStatus) {
        this.effectiveStatus = effectiveStatus;
    }

    public String getReviewStatus() {
        return reviewStatus;
    }

    public void setReviewStatus(String reviewStatus) {
        this.reviewStatus = reviewStatus;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public Long getRuleReleaseId() {
        return ruleReleaseId;
    }

    public void setRuleReleaseId(Long ruleReleaseId) {
        this.ruleReleaseId = ruleReleaseId;
    }

    public Long getTargetRecordId() {
        return targetRecordId;
    }

    public void setTargetRecordId(Long targetRecordId) {
        this.targetRecordId = targetRecordId;
    }
}
