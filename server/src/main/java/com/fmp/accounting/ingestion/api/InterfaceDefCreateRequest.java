package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 接口创建命令（P3-05）。创建一律 DRAFT，发布流转由后续票的发布/停用专用端点变更。
 */
@Schema(description = "接口创建命令")
public record InterfaceDefCreateRequest(
        @Schema(description = "接口编码（大写字母/数字/下划线，全局唯一，供上游通用接口路径引用）", example = "PAY_ORDER", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Pattern(regexp = "^[A-Z][A-Z0-9_]{0,63}$", message = "code 须为大写字母开头的字母数字下划线，最长 64")
        String code,

        @Schema(description = "接口名称", example = "付款单接口", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "描述（补充性说明）", example = "付款业务上游接入接口", nullable = true)
        @Size(max = 512, message = "description 最长 512")
        String description,

        @Schema(description = "请求幂等 ID：同一 requestId 重复提交返回首次创建结果", example = "req-20261118-0001", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "requestId 不能为空")
        @Size(max = 64, message = "requestId 最长 64")
        String requestId) {
}
