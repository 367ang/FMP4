package com.fmp.accounting.reporting.infra;

import java.time.OffsetDateTime;

/**
 * 关账检查运行行（对应表 {@code close_check_run}，属主：reporting；工单 14 / ADR-0007）。
 *
 * <p>与 {@code batch_job} 1:1（batchId 即其主键）；status 是检查结果语义
 * （CHECK_PASSED/HAS_EXCEPTIONS/FAILED），批次执行状态以 batch_job 为唯一来源。
 */
public class CloseCheckRunRow {

    private long id;
    private String period;
    private String requestId;
    private long batchId;
    private String status;
    private OffsetDateTime startedAt;
    private OffsetDateTime finishedAt;
    private String createdBy;
    private long rowVersion;
    private OffsetDateTime createdAt;

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getPeriod() {
        return period;
    }

    public void setPeriod(String period) {
        this.period = period;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public long getBatchId() {
        return batchId;
    }

    public void setBatchId(long batchId) {
        this.batchId = batchId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public OffsetDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(OffsetDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public OffsetDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(OffsetDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public long getRowVersion() {
        return rowVersion;
    }

    public void setRowVersion(long rowVersion) {
        this.rowVersion = rowVersion;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
