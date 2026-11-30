package com.fmp.accounting.reporting.infra;

import java.time.OffsetDateTime;

/**
 * 关账检查逐项结果行（对应表 {@code close_check_item}，每运行每类一行；工单 14 / ADR-0007）。
 *
 * <p>status 是检查过程结果（PASSED/EXCEPTION），不承载快照语义——快照在
 * {@code close_check_snapshot} 且不可变。resultMessage 为命中摘要（编号/单据号/金额等
 * 最小字段截断拼接）或提示项说明。
 */
public class CloseCheckItemRow {

    private long id;
    private long runId;
    private String checkType;
    private String itemKey;
    private String status;
    private String resultMessage;
    private long rowVersion;
    private OffsetDateTime updatedAt;

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public long getRunId() {
        return runId;
    }

    public void setRunId(long runId) {
        this.runId = runId;
    }

    public String getCheckType() {
        return checkType;
    }

    public void setCheckType(String checkType) {
        this.checkType = checkType;
    }

    public String getItemKey() {
        return itemKey;
    }

    public void setItemKey(String itemKey) {
        this.itemKey = itemKey;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getResultMessage() {
        return resultMessage;
    }

    public void setResultMessage(String resultMessage) {
        this.resultMessage = resultMessage;
    }

    public long getRowVersion() {
        return rowVersion;
    }

    public void setRowVersion(long rowVersion) {
        this.rowVersion = rowVersion;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
