package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 接口响应。更新时需携带其中的 {@code rowVersion} 做乐观锁（概要设计 §10.1）。
 */
@Schema(description = "接口定义")
public record InterfaceDefResponse(
        @Schema(description = "主键", example = "1") Long id,
        @Schema(description = "接口编码", example = "PAY_ORDER") String code,
        @Schema(description = "接口名称", example = "付款单接口") String name,
        @Schema(description = "描述", nullable = true) String description,
        @Schema(description = "配置状态：DRAFT/FROZEN/DISABLED（FROZEN 语义为已发布）", example = "DRAFT") String status,
        @Schema(description = "乐观锁版本号：更新时原样携带，冲突返回 409", example = "0") Long rowVersion,
        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-18T00:30:01+08:00") OffsetDateTime createdAt,
        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-18T00:30:01+08:00") OffsetDateTime updatedAt) {
}
