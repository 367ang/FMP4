package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 数据规则创建命令（P3-06）。创建一律 DRAFT，发布流转由发布/停用专用端点变更。
 *
 * <p>{@code interfaceId} 与 {@code targetType} 为绑定身份：一经创建不可变（更新请求不含）。
 */
@Schema(description = "数据规则创建命令")
public record DataRuleCreateRequest(
        @Schema(description = "数据规则编码（大写字母/数字/下划线，全局唯一）", example = "PAY_ORDER_RULE", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Pattern(regexp = "^[A-Z][A-Z0-9_]{0,63}$", message = "code 须为大写字母开头的字母数字下划线，最长 64")
        String code,

        @Schema(description = "数据规则名称", example = "付款单数据规则", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "描述（补充性说明）", example = "付款单接入目标层的数据规则", nullable = true)
        @Size(max = 512, message = "description 最长 512")
        String description,

        @Schema(description = "绑定接口 ID（绑定身份，创建后不可变）", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "interfaceId 不能为空")
        Long interfaceId,

        @Schema(description = "目标业务类型（以 TargetSpecs 注册为准：PAY_ORDER/PAY_ORDER_CANCEL）", example = "PAY_ORDER", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "targetType 不能为空")
        @Pattern(regexp = "PAY_ORDER", message = "targetType 一期仅支持 PAY_ORDER")
        String targetType,

        @Schema(description = "记录级筛选门控条件组 ID（可空=不过滤，引用 rule.filter_group）", example = "1", nullable = true)
        Long filterGroupId,

        @Schema(description = "记录级插入/更新方式：目标已有同键记录且状态为 NEW 时是否按规则更新，缺省 false", example = "false")
        Boolean updateExisting,

        @Schema(description = "请求幂等 ID：同一 requestId 重复提交返回首次创建结果", example = "req-20261119-0001", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "requestId 不能为空")
        @Size(max = 64, message = "requestId 最长 64")
        String requestId) {
}
