package com.fmp.accounting.ingestion.api;

import java.util.List;

/**
 * 显式更正响应（P3-W4-08 / issue #12）：目标记录摘要。
 *
 * @param targetId        目标记录 ID（target_record.id）
 * @param sourceRecordKey 业务唯一键（与 interface_line.source_record_key 同源）
 * @param sourceVersion   更正后的来源版本（递增值；历史经 target_record_history 追溯）
 * @param updatedFields   本次按 update_flag=true 参与更新的业务字段（trans_date/amount/
 *                        direction/currency；无字段参与为空列表——仅版本递增）
 * @param traceId         链路标识（TraceContext 当前值，空为空串）
 */
public record TargetCorrectionResponse(
        Long targetId,
        String sourceRecordKey,
        Integer sourceVersion,
        List<String> updatedFields,
        String traceId) {
}
