package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 条件叶子更新命令（P2-05）：更新携带 {@code rowVersion} 做乐观锁，冲突 409（概要设计 §10.1）。
 */
@Schema(description = "条件叶子更新命令")
public record FilterConditionUpdateRequest(
        @Schema(description = "字段名（须在字段元数据白名单内，不手输列名）", example = "amount", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "fieldName 不能为空")
        @Size(max = 128, message = "fieldName 最长 128")
        String fieldName,

        @Schema(description = "操作符：EQ/NE/GT/GE/LT/LE/BETWEEN/IN/LIKE/CONTAINS/IS_NULL/NOT_NULL", example = "GE", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "operator 不能为空")
        @Size(max = 16, message = "operator 最长 16")
        String operator,

        @Schema(description = "条件值：BETWEEN 两值以半角逗号分隔；IN 逗号分隔多值；IS_NULL/NOT_NULL 时忽略", example = "100.00", nullable = true)
        @Size(max = 512, message = "value 最长 512")
        String value,

        @Schema(description = "显示顺序，缺省沿用原值", example = "10")
        Integer displayOrder,

        @Schema(description = "乐观锁版本号：原样携带当前值，冲突返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}
