package com.fmp.accounting.reporting.infra;

import java.math.BigDecimal;

/**
 * 对账分录行（只读 SQL 结果，工单 12）：锚点范围内全部正向有效凭证的分录，
 * 供跳 B 逐分录比对（|目标列 × symbol| 对 {@code amount}）与借贷合计/币种结构检查。
 */
public class ReconciliationEntryLineRow {

    private long voucherId;
    private int lineNo;
    private long targetRecordId;
    private String direction;
    private BigDecimal amount;
    private String currency;
    private Long ruleReleaseId;

    public long getVoucherId() {
        return voucherId;
    }

    public void setVoucherId(long voucherId) {
        this.voucherId = voucherId;
    }

    public int getLineNo() {
        return lineNo;
    }

    public void setLineNo(int lineNo) {
        this.lineNo = lineNo;
    }

    public long getTargetRecordId() {
        return targetRecordId;
    }

    public void setTargetRecordId(long targetRecordId) {
        this.targetRecordId = targetRecordId;
    }

    public String getDirection() {
        return direction;
    }

    public void setDirection(String direction) {
        this.direction = direction;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public Long getRuleReleaseId() {
        return ruleReleaseId;
    }

    public void setRuleReleaseId(Long ruleReleaseId) {
        this.ruleReleaseId = ruleReleaseId;
    }
}
