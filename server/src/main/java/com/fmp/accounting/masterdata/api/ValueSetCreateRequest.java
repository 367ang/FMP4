package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 值集创建命令（概要设计 §10.1：创建命令携带 {@code requestId}，服务端唯一防重）。
 */
@Schema(description = "值集创建命令")
public record ValueSetCreateRequest(
        @Schema(description = "值集编码（大写字母/数字/下划线，全局唯一）", example = "PAY_DIRECTION", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Pattern(regexp = "^[A-Z][A-Z0-9_]{0,63}$", message = "code 须为大写字母开头的字母数字下划线，最长 64")
        String code,

        @Schema(description = "值集名称", example = "收付方向", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "描述", example = "上游收付单据方向字典", nullable = true)
        @Size(max = 512, message = "description 最长 512")
        String description,

        @Schema(description = "定义类型：FREE（自由）/ SIMILAR（类似）/ STRUCTURED（结构）；缺省为 FREE", example = "FREE")
        @Pattern(regexp = "FREE|SIMILAR|STRUCTURED", message = "definitionType 须为 FREE/SIMILAR/STRUCTURED 之一")
        String definitionType,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01", nullable = true)
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效，yyyy-MM-dd）", example = "2027-01-01", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "请求幂等 ID：同一 requestId 重复提交返回首次创建结果", example = "req-20261114-0001", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "requestId 不能为空")
        @Size(max = 64, message = "requestId 最长 64")
        String requestId) {
}
