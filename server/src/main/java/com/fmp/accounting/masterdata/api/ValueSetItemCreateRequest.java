package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 值项创建命令（P2-03）。
 */
@Schema(description = "值项创建命令")
public record ValueSetItemCreateRequest(
        @Schema(description = "值项编码（同值集内唯一）", example = "PAY", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "itemCode 不能为空")
        @Size(max = 64, message = "itemCode 最长 64")
        String itemCode,

        @Schema(description = "值项显示名", example = "支付", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "itemLabel 不能为空")
        @Size(max = 128, message = "itemLabel 最长 128")
        String itemLabel,

        @Schema(description = "显示顺序，缺省 0", example = "10")
        Integer displayOrder,

        @Schema(description = "是否显示/启用，缺省 true", example = "true")
        Boolean enabled,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01", nullable = true)
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效，yyyy-MM-dd）", example = "2027-01-01", nullable = true)
        LocalDate effectiveTo) {
}
