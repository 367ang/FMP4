package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 事件来源更新命令（P4-01BE）：仅 DRAFT 可编辑；绑定身份（模式/目标类型/基准视图）
 * 不在更新范围（一经创建不可变）；rowVersion 乐观锁（冲突 409）。
 */
@Schema(description = "事件来源更新命令")
public record EventSourceUpdateRequest(
        @Schema(description = "事件来源名称", example = "付款单成交来源", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128 字符")
        String name,

        @Schema(description = "描述", nullable = true)
        @Size(max = 512, message = "description 最长 512 字符")
        String description,

        @Schema(description = "模式一筛选条件组（空 = 全部记录；模式二必须为空）", example = "1", nullable = true)
        Long filterGroupId,

        @Schema(description = "模式二受限 SQL（模式一必须为空）", nullable = true)
        String customSql,

        @Schema(description = "乐观锁版本号（前置版本不匹配返回 409）", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}

