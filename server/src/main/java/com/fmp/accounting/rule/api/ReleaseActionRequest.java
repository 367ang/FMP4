package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * 规则发布动作命令（P2-14）：冻结/解冻共用；{@code operator} 为空时按 {@code system} 处理。
 */
@Schema(description = "规则发布动作命令（冻结/解冻）")
public record ReleaseActionRequest(
        @Schema(description = "配置类型：filter_group/mapping_def", example = "filter_group", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "configType 不能为空")
        @Pattern(regexp = "filter_group|mapping_def", message = "configType 须为 filter_group/mapping_def 之一")
        String configType,

        @Schema(description = "配置对象业务主键", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "configId 不能为空")
        Long configId,

        @Schema(description = "操作人（当前登录用户，为空时按 system）", example = "zhangsan", nullable = true)
        String operator) {
}
