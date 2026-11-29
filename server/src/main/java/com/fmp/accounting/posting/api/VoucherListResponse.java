package com.fmp.accounting.posting.api;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/**
 * 凭证列表行响应（GET /api/v1/vouchers 列表项）。
 *
 * <p>JSON 键保持 P4-12 的 snake_case 行键（显式类型化，不改名）；
 * 冲销/回滚状态为查询层展示口径；金额类动态字段在分录端点承载。
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@Schema(description = "凭证列表行")
public record VoucherListResponse(
        @Schema(description = "凭证主键", example = "101") Long id,
        @Schema(description = "凭证号", example = "SYS-20990101-0001") String voucherNo,
        @Schema(description = "凭证族：SYS/MAN", example = "SYS") String voucherFamily,
        @Schema(description = "会计日期（yyyy-MM-dd）", example = "2099-01-15") LocalDate accountingDate,
        @Schema(description = "来源类型：SYSTEM/MANUAL", example = "SYSTEM") String sourceType,
        @Schema(description = "复核状态：NOT_REQUIRED/PENDING/APPROVED/REJECTED", example = "NOT_REQUIRED") String reviewStatus,
        @Schema(description = "生效状态：INACTIVE/EFFECTIVE/ROLLED_BACK", example = "EFFECTIVE") String effectiveStatus,
        @Schema(description = "冲销状态：NONE/REVERSED", example = "NONE") String reversalStatus,
        @Schema(description = "凭证种类：NORMAL/REVERSAL", example = "NORMAL") String entryKind,
        @Schema(description = "红冲目标凭证 ID（普通凭证为 NULL）", nullable = true) Long reversalOfVoucherId,
        @Schema(description = "摘要", nullable = true) String summary,
        @Schema(description = "生成批次 ID（手工凭证为 NULL）", nullable = true) Long batchId) {
}
