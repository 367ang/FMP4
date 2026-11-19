package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 数据规则发布版本响应（P3-06）：对应 {@code rule_release}（config_type='data_rule'）快照行，
 * 不可变、versionNo 同规则配置线内递增；历史由快照保留（解冻不新建行）。
 */
@Schema(description = "数据规则发布版本响应")
public record DataRuleVersionResponse(
        @Schema(description = "快照主键（rule_release.release_id，执行批次固定引用）", example = "1")
        Long id,

        @Schema(description = "数据规则 ID", example = "1")
        Long dataRuleId,

        @Schema(description = "版本号（同规则配置线内从 1 递增）", example = "1")
        Integer versionNo,

        @Schema(description = "内容快照 JSON（规则头 + 字段传递行）")
        String contentJson,

        @Schema(description = "内容哈希（规范序列化后 SHA-256 十六进制 64 字符）", example = "3f1a…（64 位）")
        String contentHash,

        @Schema(description = "依赖版本快照 JSON（筛选组树 + 映射定义 + 值集 + 接口绑定 + 目标结构）")
        String dependencyJson,

        @Schema(description = "发布操作人", example = "system")
        String operator,

        @Schema(description = "发布时间（ISO 8601）", example = "2026-11-19T10:00:00+08:00")
        OffsetDateTime createdAt) {
}
