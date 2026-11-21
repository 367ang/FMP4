package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 事件来源创建命令（P4-01BE）。
 *
 * <p>绑定身份（sourceMode/targetType/baseView）一经创建不可变；模式语义——
 * {@code TARGET_TABLE} 仅允许 filterGroupId（可选）、禁止 customSql；
 * {@code SQL_VIEW} 必须提供 customSql、禁止 filterGroupId（范围由受限 SQL 界定）。
 * 命令携带 requestId 幂等（概要设计 §10.1）。
 */
@Schema(description = "事件来源创建命令")
public record EventSourceCreateRequest(
        @Schema(description = "事件来源编码，全局唯一", example = "ES-PAY-ORDER-DEFAULT", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Size(max = 64, message = "code 最长 64 字符")
        String code,

        @Schema(description = "事件来源名称", example = "付款单成交来源", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128 字符")
        String name,

        @Schema(description = "描述", example = "付款单成交数据（目标表模式）", nullable = true)
        @Size(max = 512, message = "description 最长 512 字符")
        String description,

        @Schema(description = "来源模式：TARGET_TABLE 目标表（模式一）/ SQL_VIEW 受限 SQL 视图（模式二）",
                example = "TARGET_TABLE", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "sourceMode 不能为空")
        String sourceMode,

        @Schema(description = "基准目标类型（一期仅 PAY_ORDER）", example = "PAY_ORDER", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "targetType 不能为空")
        String targetType,

        @Schema(description = "绑定的逻辑视图（须与 targetType 匹配，如 v_tgt_pay_order）",
                example = "v_tgt_pay_order", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "baseView 不能为空")
        String baseView,

        @Schema(description = "模式一可选筛选条件组（软引用 rule.filter_group，空 = 全部记录；模式二必须为空）",
                example = "1", nullable = true)
        Long filterGroupId,

        @Schema(description = "模式二受限 SQL（单条 SELECT；模式一必须为空）", nullable = true)
        String customSql,

        @Schema(description = "创建幂等 ID", example = "f47ac10b-58cc-4372-a567-0e02b2c3d479", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "requestId 不能为空")
        String requestId) {
}

