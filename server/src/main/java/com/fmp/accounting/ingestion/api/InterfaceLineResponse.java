package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 接口记录行分页查询响应（P3-05，概要设计 §10.3 预留 {@code /interface-lines} 端点）：
 * {@code GET /api/v1/ingestion/interface-lines?batchId=&status=&page=&pageSize=}。
 *
 * <p>承载每行的验证状态与结构化错误明细（recordIndex/fieldPath/rule/message），
 * 为票 09 前端错误展示提供数据；不含报文原文（原文经批次留痕列排查，敏感信息不出查询通道）。
 */
@Schema(description = "接口记录行（接收事实，验证状态与结构化错误明细）")
public record InterfaceLineResponse(
        @Schema(description = "行 ID", example = "101") Long id,
        @Schema(description = "批次 ID（ingest_request.id）", example = "1") Long batchId,
        @Schema(description = "接口编码", example = "PAY_ORDER") String interfaceCode,
        @Schema(description = "行序号（1 起）", example = "1") Integer lineNo,
        @Schema(description = "业务单号（缺失时为业务键组合值或失败占位键）", example = "PAY20261101001") String bizNo,
        @Schema(description = "业务唯一键（验证失败行为 INVALID|batchId|lineNo 占位键）",
                example = "PAY20261101001|2026-11-01") String sourceRecordKey,
        @Schema(description = "行状态：VALIDATED 已校验待同步 / REJECTED 验证失败已留痕 / "
                + "SYNCED 目标同步完成 / SYNC_FAILED 目标同步失败（P3-07 起含同步终态）",
                example = "REJECTED") String status,
        @Schema(description = "错误摘要（拒绝项数与首条说明；通过行为空）", example = "验证拒绝 2 项：……") String errorMessage,
        @Schema(description = "结构化错误明细（fieldCode/rule/message/recordIndex/fieldPath；通过行为空）")
        List<Map<String, Object>> errorDetails,
        @Schema(description = "接收时间") OffsetDateTime receivedAt) {
}
