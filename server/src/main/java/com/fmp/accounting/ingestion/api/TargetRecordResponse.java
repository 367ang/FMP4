package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 目标记录列表项（P3-W4-09 / issue #13）：
 * {@code GET /api/v1/ingestion/target-records?targetType=&accountingStatus=&accountingDateFrom=&accountingDateTo=&bizNo=&sourceRecordKey=&page=&pageSize=}。
 *
 * <p>统一控制字段全量透出（V14 target_record）；业务字段（金额等）在穿透详情展示，
 * 列表不跨业务扩展表拼装。金额类字段不进本响应（列表无金额列，金额仅格式化展示于穿透详情）。
 */
@Schema(description = "目标记录（统一控制字段，target_record）")
public record TargetRecordResponse(
        @Schema(description = "目标记录 ID", example = "1") Long id,
        @Schema(description = "目标业务类型", example = "PAY_ORDER") String targetType,
        @Schema(description = "业务单号", example = "PAY20260115001") String bizNo,
        @Schema(description = "会计日期（yyyy-MM-dd；历史补推按报文映射值归期）", example = "2026-01-15") LocalDate accountingDate,
        @Schema(description = "入账状态：NEW/NO_POSTING/GENERATED/GENERATED_ERROR/REV_GENERATED",
                example = "NEW") String accountingStatus,
        @Schema(description = "冲销状态（P4 启用）") String reversalStatus,
        @Schema(description = "冲销日期（P4 启用）") LocalDate reversalDate,
        @Schema(description = "当前错误摘要（完整处理历史经穿透详情的 target_record_history）") String remark,
        @Schema(description = "最近处理批次 ID（P4 启用，一期为空）") Long batchId,
        @Schema(description = "来源接口行 ID（interface_line.id，来源完整）", example = "101") Long sourceLineId,
        @Schema(description = "业务唯一键", example = "PAY20260115001|2026-01-15") String sourceRecordKey,
        @Schema(description = "来源版本（1 为初版，显式更正递增）", example = "1") Integer sourceVersion,
        @Schema(description = "来源请求报文哈希（与 ingest_request.payload_hash 同源）") String sourcePayloadHash,
        @Schema(description = "乐观锁版本号", example = "0") Integer rowVersion,
        @Schema(description = "创建时间") OffsetDateTime createdAt,
        @Schema(description = "最后更新时间") OffsetDateTime updatedAt) {
}
