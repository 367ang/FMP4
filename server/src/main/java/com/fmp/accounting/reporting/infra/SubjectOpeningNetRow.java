package com.fmp.accounting.reporting.infra;

import java.math.BigDecimal;

/**
 * 科目期初净额行（只读 SQL 结果，工单 03）：报表层级科目 × 币种在期间开始日之前的
 * {@code debit − credit} 累计净额（可正可负，方向由领域层推导），附科目展示快照。
 */
public class SubjectOpeningNetRow {

    private long subjectId;
    private String subjectCode;
    private String subjectName;
    private int subjectLevel;
    private String rootCode;
    private String rootName;
    private String parentCode;
    private String parentName;
    private String currency;
    private BigDecimal openingNet;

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

    public BigDecimal getOpeningNet() {
        return openingNet;
    }

    public void setOpeningNet(BigDecimal openingNet) {
        this.openingNet = openingNet;
    }
}
