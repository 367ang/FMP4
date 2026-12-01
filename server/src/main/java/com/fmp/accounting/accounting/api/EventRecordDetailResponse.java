package com.fmp.accounting.accounting.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 事件账务记录详情响应（GET /api/v1/accounting-events/{eventId}/records/{recordId}）：
 * 目标记录全量 + 处理历史 + 原单穿透至接口行。
 *
 * <p>JSON 键保持 P4-12 的 camelCase（显式类型化，不改名）；
 * 无来源接口行时 {@code sourceLine} 为 null。
 */
@Schema(description = "事件账务记录详情")
public record EventRecordDetailResponse(
        @Schema(description = "会计事件 ID", example = "995001") Long eventId,
        @Schema(description = "目标记录（snake_case 行键，与列表一致）") EventRecordListResponse record,
        @Schema(description = "处理历史（append-only，完整 remark）") List<EventAttemptResponse> attempts,
        @Schema(description = "原单穿透接口行（无来源为 null）", nullable = true) EventSourceLineResponse sourceLine) {
}
