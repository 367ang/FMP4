package com.fmp.accounting.reporting.infra;

import java.time.OffsetDateTime;

/**
 * 关账检查接口行命中行（只读 SQL 结果，工单 14）：接口失败行（REJECTED/SYNC_FAILED，
 * 按接收月归期）——命中清单最小字段（ID/接口编码/单据号/状态/错误摘要/接收时间）。
 */
public class CloseCheckLineHitRow {

    private long lineId;
    private String interfaceCode;
    private String bizNo;
    private String status;
    private String errorMessage;
    private OffsetDateTime receivedAt;

    public long getLineId() {
        return lineId;
    }

    public void setLineId(long lineId) {
        this.lineId = lineId;
    }

    public String getInterfaceCode() {
        return interfaceCode;
    }

    public void setInterfaceCode(String interfaceCode) {
        this.interfaceCode = interfaceCode;
    }

    public String getBizNo() {
        return bizNo;
    }

    public void setBizNo(String bizNo) {
        this.bizNo = bizNo;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public OffsetDateTime getReceivedAt() {
        return receivedAt;
    }

    public void setReceivedAt(OffsetDateTime receivedAt) {
        this.receivedAt = receivedAt;
    }
}
