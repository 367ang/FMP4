package com.fmp.accounting.reporting.infra;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 关账检查凭证类命中行（只读 SQL 结果，工单 14）：未复核手工凭证 / 借贷不平凭证 /
 * 回滚投影不一致三类共用——命中清单最小字段（ID/凭证号/会计日期/摘要/币种/借贷合计），
 * 服务层拼接为 result_message 摘要（不做逐对象穿透，工单 14 未含）。
 *
 * <p>仅 UNBALANCED_VOUCHERS 命中行填写 currency/debitAmount/creditAmount（按凭证 × 币种聚合）。
 */
public class CloseCheckVoucherHitRow {

    private long voucherId;
    private String voucherNo;
    private LocalDate accountingDate;
    private String summary;
    private String currency;
    private BigDecimal debitAmount;
    private BigDecimal creditAmount;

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

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public BigDecimal getDebitAmount() {
        return debitAmount;
    }

    public void setDebitAmount(BigDecimal debitAmount) {
        this.debitAmount = debitAmount;
    }

    public BigDecimal getCreditAmount() {
        return creditAmount;
    }

    public void setCreditAmount(BigDecimal creditAmount) {
        this.creditAmount = creditAmount;
    }
}
