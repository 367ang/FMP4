package com.fmp.accounting.accounting.api;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 原单穿透接口行响应（E取消 记录穿透 B → 取消接口行）。
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@Schema(description = "原单穿透接口行")
public record EventSourceLineResponse(
        @Schema(description = "接口行 ID", example = "31") Long sourceLineId,
        @Schema(description = "接口编码", example = "PAY_ORDER") String interfaceCode,
        @Schema(description = "接口行行号", example = "1") Integer lineNo,
        @Schema(description = "接口行业务单号", example = "PAY20261101001") String lineBizNo,
        @Schema(description = "接口行状态", example = "SYNCED") String lineStatus) {
}
