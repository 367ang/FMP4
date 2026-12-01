package com.fmp.accounting.reporting.infra;

import java.time.LocalDate;

/**
 * 关账检查目标记录类命中行（只读 SQL 结果，工单 14）：生成失败记录 / 未生成记录（提示项）
 * 两类共用——命中清单最小字段（ID/单据号/目标类型/会计日期/错误摘要）。
 */
public class CloseCheckTargetHitRow {

    private long targetRecordId;
    private String bizNo;
    private String targetType;
    private LocalDate accountingDate;
    private String remark;

    public long getTargetRecordId() {
        return targetRecordId;
    }

    public void setTargetRecordId(long targetRecordId) {
        this.targetRecordId = targetRecordId;
    }

    public String getBizNo() {
        return bizNo;
    }

    public void setBizNo(String bizNo) {
        this.bizNo = bizNo;
    }

    public String getTargetType() {
        return targetType;
    }

    public void setTargetType(String targetType) {
        this.targetType = targetType;
    }

    public LocalDate getAccountingDate() {
        return accountingDate;
    }

    public void setAccountingDate(LocalDate accountingDate) {
        this.accountingDate = accountingDate;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
