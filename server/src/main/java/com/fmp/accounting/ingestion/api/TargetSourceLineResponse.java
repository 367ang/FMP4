package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 目标穿透 · 来源接口行（P3-W4-09 / issue #13）：目标记录经 {@code source_line_id} 追溯的
 * {@code interface_line} 行全量透出——原始报文（linePayload）、规范化值（lineValues）、
 * 业务唯一键与行级报文哈希，为「目标 → 来源」定位提供完整链路。
 */
@Schema(description = "来源接口行（原始报文、规范化值、唯一键与行级哈希）")
public record TargetSourceLineResponse(
        @Schema(description = "行 ID（interface_line.id = target_record.source_line_id）", example = "101") Long id,
        @Schema(description = "所属批次 ID（ingest_request.id）", example = "1") Long batchId,
        @Schema(description = "接口编码", example = "PAY_ORDER") String interfaceCode,
        @Schema(description = "行序号（1 起）", example = "1") Integer lineNo,
        @Schema(description = "业务单号", example = "PAY20260115001") String bizNo,
        @Schema(description = "业务唯一键（与目标 source_record_key 同源）",
                example = "PAY20260115001|2026-01-15") String sourceRecordKey,
        @Schema(description = "行原始报文（JSON 文本，接收时原样留痕）") String linePayload,
        @Schema(description = "行规范化值（键为接口发布版本行字段编码）") String lineValues,
        @Schema(description = "行级报文哈希（sha256(jsonb 规范文本)，与 V19 处理历史 input_line_hash 同源）")
        String payloadHash,
        @Schema(description = "行状态：VALIDATED/SYNCED/SYNC_FAILED/REJECTED", example = "SYNCED") String status,
        @Schema(description = "接收时间") OffsetDateTime receivedAt) {
}
