package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 事件来源响应（P4-01BE）：对应 {@code event_source} 一行。
 */
@Schema(description = "事件来源")
public record EventSourceResponse(
        @Schema(description = "主键（会计事件按 eventSourceId 一对一引用，包 02）", example = "1")
        Long id,

        @Schema(description = "编码，全局唯一", example = "ES-PAY-ORDER-DEFAULT")
        String code,

        @Schema(description = "名称", example = "付款单成交来源")
        String name,

        @Schema(description = "描述", example = "付款单成交数据（目标表模式）", nullable = true)
        String description,

        @Schema(description = "来源模式：TARGET_TABLE/SQL_VIEW", example = "TARGET_TABLE")
        String sourceMode,

        @Schema(description = "基准目标类型", example = "PAY_ORDER")
        String targetType,

        @Schema(description = "绑定的逻辑视图", example = "v_tgt_pay_order")
        String baseView,

        @Schema(description = "模式一筛选条件组（空 = 全部记录）", example = "1", nullable = true)
        Long filterGroupId,

        @Schema(description = "模式二受限 SQL 文本（模式一为空）", nullable = true)
        String customSql,

        @Schema(description = "状态：DRAFT/FROZEN/DISABLED", example = "DRAFT")
        String status,

        @Schema(description = "乐观锁版本号", example = "0")
        Long rowVersion,

        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-22T10:00:00+08:00")
        OffsetDateTime createdAt,

        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-22T10:00:00+08:00")
        OffsetDateTime updatedAt) {
}

