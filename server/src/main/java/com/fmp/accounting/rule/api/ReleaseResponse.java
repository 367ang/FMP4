package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 规则发布快照响应（P2-14）：对应 {@code rule_release} 一行（不可变快照）。
 *
 * <p>{@code contentHash} 为 content_json 规范序列化后的 SHA-256 十六进制 64 字符，
 * 执行批次据此校验快照完整性（账务红线第 4/8 条）。
 */
@Schema(description = "规则发布快照")
public record ReleaseResponse(
        @Schema(description = "快照主键（执行批次固定引用 release_id）", example = "1")
        Long releaseId,

        @Schema(description = "配置类型：filter_group/mapping_def", example = "filter_group")
        String configType,

        @Schema(description = "配置对象业务主键", example = "1")
        Long configId,

        @Schema(description = "配置线内递增版本号", example = "1")
        Integer versionNo,

        @Schema(description = "冻结时打包的可执行内容快照（JSON）")
        String contentJson,

        @Schema(description = "内容哈希（SHA-256 十六进制 64 字符）",
                example = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
        String contentHash,

        @Schema(description = "依赖版本快照（JSON，内联或固定精确版本）", nullable = true)
        String dependencyJson,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效，yyyy-MM-dd）", example = "2027-01-01", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "冻结操作人", example = "zhangsan")
        String operator,

        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-14T18:00:00+08:00")
        OffsetDateTime createdAt) {
}
