package com.fmp.accounting.reporting.infra;

import java.math.BigDecimal;

/**
 * 科目发生额聚合行（只读 SQL 结果，工单 03）：报表层级科目 × 币种 × 期间的发生额合计，
 * 附科目展示快照（编码/名称/级别与所属一级、直接上级）。
 *
 * <p>日/月同一来源 {@code subject_daily_activity}（只含有效凭证投影，天然排除未复核/失败/已回滚）；
 * 月维度 period 为 yyyy-MM、日维度为 yyyy-MM-dd。
 */
public class SubjectActivityAggregateRow {

    private long subjectId;
    private String subjectCode;
    private String subjectName;
    private int subjectLevel;
    private String rootCode;
    private String rootName;
    private String parentCode;
    private String parentName;
    private String currency;
    private String period;
    private BigDecimal debitAmount;
    private BigDecimal creditAmount;

    public long getSubjectId() {
        return subjectId;
    }

    public void setSubjectId(long subjectId) {
        this.subjectId = subjectId;
    }

    public String getSubjectCode() {
        return subjectCode;
    }

    public void setSubjectCode(String subjectCode) {
        this.subjectCode = subjectCode;
    }

    public String getSubjectName() {
        return subjectName;
    }

    public void setSubjectName(String subjectName) {
        this.subjectName = subjectName;
    }

    public int getSubjectLevel() {
        return subjectLevel;
    }

    public void setSubjectLevel(int subjectLevel) {
        this.subjectLevel = subjectLevel;
    }

    public String getRootCode() {
        return rootCode;
    }

    public void setRootCode(String rootCode) {
        this.rootCode = rootCode;
    }

    public String getRootName() {
        return rootName;
    }

    public void setRootName(String rootName) {
        this.rootName = rootName;
    }

    public String getParentCode() {
        return parentCode;
    }

    public void setParentCode(String parentCode) {
        this.parentCode = parentCode;
    }

    public String getParentName() {
        return parentName;
    }

    public void setParentName(String parentName) {
        this.parentName = parentName;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getPeriod() {
        return period;
    }

    public void setPeriod(String period) {
        this.period = period;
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
