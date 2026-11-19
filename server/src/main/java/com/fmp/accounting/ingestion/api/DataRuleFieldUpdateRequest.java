package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 数据规则字段行更新命令（P3-06）：更新携带 {@code rowVersion} 做乐观锁，冲突 409。
 */
@Schema(description = "数据规则字段行更新命令")
public record DataRuleFieldUpdateRequest(
        @Schema(description = "目标字段编码（候选来自 filter_field_meta 中 v_tgt_pay_order 暴露的字段，同规则内唯一）", example = "amount", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "targetField 不能为空")
        @Size(max = 64, message = "targetField 最长 64")
        String targetField,

        @Schema(description = "取值方式：SOURCE_FIELD/CONSTANT/MAPPING", example = "SOURCE_FIELD", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "sourceType 不能为空")
        @Pattern(regexp = "SOURCE_FIELD|CONSTANT|MAPPING", message = "sourceType 须为 SOURCE_FIELD/CONSTANT/MAPPING 之一")
        String sourceType,

        @Schema(description = "来源字段编码（sourceType=SOURCE_FIELD 时必填）", example = "bizNo", nullable = true)
        @Size(max = 64, message = "sourceFieldCode 最长 64")
        String sourceFieldCode,

        @Schema(description = "常数值（sourceType=CONSTANT 时必填）", example = "CNY", nullable = true)
        String constantValue,

        @Schema(description = "映射定义 ID（sourceType=MAPPING 时必填）", example = "1", nullable = true)
        Long mappingDefId,

        @Schema(description = "金额符号：+1/-1（仅目标字段为 DECIMAL 类型时可配 -1），缺省 +1", example = "+1")
        @Pattern(regexp = "\\+1|-1", message = "symbol 须为 +1/-1 之一")
        String symbol,

        @Schema(description = "字段级更新旗标：仅规则 updateExisting=true 时该字段参与更新，缺省 false", example = "false")
        Boolean updateFlag,

        @Schema(description = "显示顺序，缺省 0", example = "10")
        Integer displayOrder,

        @Schema(description = "乐观锁版本号：原样携带当前值，冲突返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}
