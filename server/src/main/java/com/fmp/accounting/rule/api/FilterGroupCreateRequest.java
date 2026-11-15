package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 条件组创建命令（P2-05）。{@code logic} 缺省 AND；创建一律 DRAFT，状态由冻结/解冻专用端点变更（账务红线第 5 条）；
 * {@code parentGroupId} 为空表示顶层（组嵌套由 service 校验父组存在）。
 */
@Schema(description = "条件组创建命令")
public record FilterGroupCreateRequest(
        @Schema(description = "条件组编码（全局唯一）", example = "PAY_ORDER_FILTER", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Size(max = 64, message = "code 最长 64")
        String code,

        @Schema(description = "条件组名称", example = "付款单筛选", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "组内子项间逻辑：AND/OR，缺省 AND", example = "AND")
        @Pattern(regexp = "AND|OR", message = "logic 须为 AND/OR 之一")
        String logic,

        @Schema(description = "父条件组 ID（空表示顶层，支持组嵌套）", example = "1", nullable = true)
        Long parentGroupId,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "effectiveFrom 不能为空")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效，yyyy-MM-dd）", example = "2027-01-01", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "请求幂等 ID：同一 requestId 重复提交返回首次创建结果", example = "req-20261114-0001", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "requestId 不能为空")
        @Size(max = 64, message = "requestId 最长 64")
        String requestId) {
}
