package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 映射行更新命令（P2-12）：更新携带 {@code rowVersion} 做乐观锁，冲突 409（概要设计 §10.1）。
 */
@Schema(description = "映射行更新命令")
public record MappingItemUpdateRequest(
        @Schema(description = "目标字段名（同一映射内唯一，字段名通过元数据选择）", example = "subject_code", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "targetField 不能为空")
        @Size(max = 128, message = "targetField 最长 128")
        String targetField,

        @Schema(description = "取值方式：SOURCE/CONSTANT/VALUESET/CONCAT", example = "SOURCE", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "valueMethod 不能为空")
        @Pattern(regexp = "SOURCE|CONSTANT|VALUESET|CONCAT", message = "valueMethod 须为 SOURCE/CONSTANT/VALUESET/CONCAT 之一")
        String valueMethod,

        @Schema(description = "来源字段名（取值方式为 SOURCE/CONCAT 时必填）", example = "pay_amount", nullable = true)
        @Size(max = 128, message = "sourceField 最长 128")
        String sourceField,

        @Schema(description = "常数值（取值方式为 CONSTANT 时必填）", example = "CNY", nullable = true)
        @Size(max = 512, message = "constantValue 最长 512")
        String constantValue,

        @Schema(description = "值集 ID（取值方式为 VALUESET 时必填，引用 value_set(id)）", example = "1", nullable = true)
        Long valueSetId,

        @Schema(description = "符号（如 +/×/拼接符，预留）", example = "+", nullable = true)
        @Size(max = 16, message = "symbol 最长 16")
        String symbol,

        @Schema(description = "拼接顺序（取值方式为 CONCAT 时必填）", example = "1", nullable = true)
        Integer concatOrder,

        @Schema(description = "显示顺序，缺省沿用原值", example = "10")
        Integer displayOrder,

        @Schema(description = "乐观锁版本号：原样携带当前值，冲突返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}
