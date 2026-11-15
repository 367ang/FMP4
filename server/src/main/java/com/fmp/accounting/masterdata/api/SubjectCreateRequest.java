package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 科目创建命令（P2-06）。
 *
 * <p>{@code code} 为「本级编码段」：无上级（{@code parentId == null}，一级科目）时即完整编码；
 * 有上级时服务端按「父级编码 + 本级段」生成完整编码（PRD §4.2「科目编码根据规则生成」）。
 */
@Schema(description = "科目创建命令")
public record SubjectCreateRequest(
        @Schema(description = "上级科目 ID，NULL 表示一级科目", example = "1", nullable = true)
        Long parentId,

        @Schema(description = "本级编码段：无上级时为完整编码；有上级时为追加在父级编码后的段",
                example = "01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Size(max = 64, message = "code 最长 64")
        String code,

        @Schema(description = "科目名称", example = "库存现金", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "英文名称", nullable = true)
        @Size(max = 128, message = "nameEn 最长 128")
        String nameEn,

        @Schema(description = "科目级别：1/2/3（与上级科目级别一致）", example = "2", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "level 不能为空")
        @Min(value = 1, message = "level 最小为 1")
        @Max(value = 3, message = "level 最大为 3")
        Integer level,

        @Schema(description = "六类科目属性编码（会计科目属性值集）", example = "ASSET", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "attribute 不能为空")
        @Size(max = 32, message = "attribute 最长 32")
        String attribute,

        @Schema(description = "余额方向：DEBIT/CREDIT", example = "DEBIT", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "balanceDirection 不能为空")
        @Pattern(regexp = "DEBIT|CREDIT", message = "balanceDirection 须为 DEBIT/CREDIT 之一")
        String balanceDirection,

        @Schema(description = "币种（币种值集）", example = "CNY", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "currency 不能为空")
        @Size(max = 8, message = "currency 最长 8")
        String currency,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "effectiveFrom 不能为空")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效，yyyy-MM-dd）", example = "2027-01-01", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "说明", nullable = true)
        @Size(max = 512, message = "remark 最长 512")
        String remark,

        @Schema(description = "请求幂等 ID：同一 requestId 重复提交返回首次创建结果", example = "req-20261114-0001", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "requestId 不能为空")
        @Size(max = 64, message = "requestId 最长 64")
        String requestId) {
}
