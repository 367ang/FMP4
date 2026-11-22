package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * 分录取值行命令（P4-03BE）：凭证表字段 × 取值段；取值方式与必填项相容由后端校验。
 */
@Schema(description = "分录取值行命令")
public record AccountingRuleFieldRequest(
        @Schema(description = "凭证表字段编码（须从凭证表字段元数据选择，不手输）", example = "VALUE1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "voucherFieldCode 不能为空")
        String voucherFieldCode,

        @Schema(description = "取值方式：SOURCE_FIELD 来源视图列 / MAPPING 映射定义 / CONSTANT 常数",
                example = "SOURCE_FIELD", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "valueMethod 不能为空")
        String valueMethod,

        @Schema(description = "来源视图列（SOURCE_FIELD 必填；事件来源视图列）", example = "biz_no", nullable = true)
        String sourceField,

        @Schema(description = "映射定义 ID（MAPPING 必填；targetField 约定与凭证字段编码对应）", example = "1", nullable = true)
        Long mappingDefId,

        @Schema(description = "常数值（CONSTANT 必填；执行期按凭证字段类型解析）", nullable = true)
        String constantValue,

        @Schema(description = "符号：数值/金额字段可配 -1 取相反数（缺省 +1）", example = "+1", nullable = true)
        @Pattern(regexp = "[+-]1", message = "symbol 须为 +1/-1")
        String symbol,

        @Schema(description = "拼接顺序（同字段多行取值段按升序拼接）", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "concatOrder 不能为空")
        Integer concatOrder) {
}

