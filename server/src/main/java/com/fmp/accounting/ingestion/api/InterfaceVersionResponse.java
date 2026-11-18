package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 接口发布版本响应（P3-07）：发布动作返回值与版本历史行。
 */
@Schema(description = "接口发布版本（不可变，version_no 同接口内递增）")
public record InterfaceVersionResponse(
        @Schema(description = "版本主键", example = "1") Long id,
        @Schema(description = "接口 ID", example = "1") Long interfaceId,
        @Schema(description = "版本号（同接口内从 1 递增）", example = "1") Integer versionNo,
        @Schema(description = "内容快照 JSON（头定义 + 全部字段行）") String contentJson,
        @Schema(description = "内容哈希（规范序列化后 SHA-256 十六进制 64 字符）", example = "3f1a…（64 位）") String contentHash,
        @Schema(description = "发布操作人", example = "system") String operator,
        @Schema(description = "发布时间（ISO 8601）", example = "2026-11-18T00:30:01+08:00") OffsetDateTime createdAt) {
}
