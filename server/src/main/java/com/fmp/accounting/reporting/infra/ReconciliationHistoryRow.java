package com.fmp.accounting.reporting.infra;

/**
 * 目标处理历史行（只读 SQL 结果，工单 13 跳 A）：{@code target_record_history} 为 append-only
 * （ingestion 属主表，reporting 自有只读 SQL）——每行记录该次处理实际使用的数据规则发布版本
 * {@code rule_release_id}（账务红线第 4 条版本固定）。跳 A 求值按任务口径取该目标记录
 * created_at 最大的一行（最近一次处理版本）。
 */
public class ReconciliationHistoryRow {

    private long targetRecordId;

    /** 本次处理使用的数据规则发布快照 ID（rule_release.config_type='data_rule'） */
    private Long ruleReleaseId;

    public long getTargetRecordId() {
        return targetRecordId;
    }

    public void setTargetRecordId(long targetRecordId) {
        this.targetRecordId = targetRecordId;
    }

    public Long getRuleReleaseId() {
        return ruleReleaseId;
    }

    public void setRuleReleaseId(Long ruleReleaseId) {
        this.ruleReleaseId = ruleReleaseId;
    }
}
