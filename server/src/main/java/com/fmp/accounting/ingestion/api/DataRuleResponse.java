package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 数据规则响应（P3-06）。
 */
@Schema(description = "数据规则响应")
public record DataRuleResponse(
        @Schema(description = "主键", example = "1")
        Long id,

        @Schema(description = "数据规则编码", example = "PAY_ORDER_RULE")
        String code,

        @Schema(description = "数据规则名称", example = "付款单数据规则")
        String name,

        @Schema(description = "描述", nullable = true)
        String description,

        @Schema(description = "绑定接口 ID（绑定身份，创建后不可变）", example = "1")
        Long interfaceId,

        @Schema(description = "目标业务类型（以 TargetSpecs 注册为准）", example = "PAY_ORDER")
        String targetType,

        @Schema(description = "记录级筛选门控条件组 ID（空=不过滤）", example = "1", nullable = true)
        Long filterGroupId,

        @Schema(description = "插入/更新方式：目标已有同键记录且状态为 NEW 时是否按规则更新", example = "false")
        Boolean updateExisting,

        @Schema(description = "配置状态：DRAFT/FROZEN/DISABLED（FROZEN 语义为已发布）", example = "DRAFT")
        String status,

        @Schema(description = "乐观锁版本号", example = "0")
        Long rowVersion,

        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-19T10:00:00+08:00")
        OffsetDateTime createdAt,

        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-19T10:00:00+08:00")
        OffsetDateTime updatedAt) {
}
