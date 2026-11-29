package com.fmp.accounting.reporting.infra;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 科目明细账分录行（只读 SQL 结果，工单 05）：某三级科目某月有效凭证（{@code EFFECTIVE}）的分录，
 * 附凭证号与会计日期（凭证头冗余列，控制查询范围）。
 */
public class SubjectEntryLineRow {

    private long voucherId;
    private String voucherNo;
    private LocalDate accountingDate;
    private String summary;
    private String direction;
    private BigDecimal amount;
    private String currency;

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

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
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
}
