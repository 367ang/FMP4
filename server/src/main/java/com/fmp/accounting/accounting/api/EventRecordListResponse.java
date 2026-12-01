package com.fmp.accounting.accounting.api;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/**
 * 事件账务记录行响应（GET /api/v1/accounting-events/{eventId}/records 列表项）。
 *
 * <p>JSON 键保持 P4-12 的 snake_case 行键（显式类型化，不改名）；remark 完整随行。
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@Schema(description = "事件账务记录行")
public record EventRecordListResponse(
        @Schema(description = "目标记录主键", example = "201") Long id,
        @Schema(description = "目标类型", example = "PAY_ORDER") String targetType,
        @Schema(description = "业务单号", example = "PAY20261101001") String bizNo,
        @Schema(description = "会计日期（yyyy-MM-dd）", example = "2099-01-15") LocalDate accountingDate,
        @Schema(description = "账务状态：NEW/GENERATED/GENERATED_ERROR/REV_GENERATED/NO_POSTING",
                example = "GENERATED") String accountingStatus,
        @Schema(description = "冲销状态：NONE/REVERSED", example = "NONE") String reversalStatus,
        @Schema(description = "冲销日期（未冲销为 NULL）", nullable = true) LocalDate reversalDate,
        @Schema(description = "处理说明（完整随行，失败可定位）", nullable = true) String remark,
        @Schema(description = "生成批次 ID（未生成为 NULL）", nullable = true) Long batchId,
        @Schema(description = "来源接口行 ID（无来源为 NULL）", nullable = true) Long sourceLineId) {
}
