package com.fmp.accounting.job.domain;

import java.time.OffsetDateTime;

/**
 * 计划任务定义。对应表 scheduled_job。
 * 调度器只负责据此创建 batch_job，不直接执行业务。
 * next_run_at/last_run_at 为调度元数据（V21）：到期扫描与 CAS 防并发双触发，
 * 属调度行为非业务规则（红线 8 的 now() 禁令不约束调度元数据）。
 */
public class ScheduledJob {

    private Long id;
    private String jobCode;
    private String jobType;
    private String cron;
    private String params;
    private boolean enabled;
    /** 下次到期时间（cron 推进；null 表示从未排期，调度器首个周期初始化） */
    private OffsetDateTime nextRunAt;
    /** 最近一次触发创建批次的时间 */
    private OffsetDateTime lastRunAt;
    private int rowVersion;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getJobCode() {
        return jobCode;
    }

    public void setJobCode(String jobCode) {
        this.jobCode = jobCode;
    }

    public String getJobType() {
        return jobType;
    }

    public void setJobType(String jobType) {
        this.jobType = jobType;
    }

    public String getCron() {
        return cron;
    }

    public void setCron(String cron) {
        this.cron = cron;
    }

    public String getParams() {
        return params;
    }

    public void setParams(String params) {
        this.params = params;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public OffsetDateTime getNextRunAt() {
        return nextRunAt;
    }

    public void setNextRunAt(OffsetDateTime nextRunAt) {
        this.nextRunAt = nextRunAt;
    }

    public OffsetDateTime getLastRunAt() {
        return lastRunAt;
    }

    public void setLastRunAt(OffsetDateTime lastRunAt) {
        this.lastRunAt = lastRunAt;
    }

    public int getRowVersion() {
        return rowVersion;
    }

    public void setRowVersion(int rowVersion) {
        this.rowVersion = rowVersion;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
