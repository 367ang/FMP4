package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 科目更新命令（P2-06）：更新携带 {@code rowVersion} 做乐观锁，冲突 409（概要设计 §10.1）。
 *
 * <p>编码/级别/属性/余额方向为不可改项：命令仍携带完整值，服务端与库中值比对，
 * 不一致拒绝（PRD §4.2「不允许修改编码、余额方向、属性、级别」）。
 */
@Schema(description = "科目更新命令")
public record SubjectUpdateRequest(
        @Schema(description = "科目编码（完整编码，不可修改）", example = "100101", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Size(max = 64, message = "code 最长 64")
        String code,

        @Schema(description = "科目名称", example = "库存现金-人民币", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "英文名称", nullable = true)
        @Size(max = 128, message = "nameEn 最长 128")
        String nameEn,

        @Schema(description = "科目级别：1/2/3（不可修改）", example = "2", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "level 不能为空")
        Integer level,

        @Schema(description = "六类科目属性编码（不可修改）", example = "ASSET", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "attribute 不能为空")
        @Size(max = 32, message = "attribute 最长 32")
        String attribute,

        @Schema(description = "余额方向：DEBIT/CREDIT（不可修改）", example = "DEBIT", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "balanceDirection 不能为空")
        @Pattern(regexp = "DEBIT|CREDIT", message = "balanceDirection 须为 DEBIT/CREDIT 之一")
        String balanceDirection,

        @Schema(description = "币种（币种值集）", example = "CNY", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "currency 不能为空")
        @Size(max = 8, message = "currency 最长 8")
        String currency,

        @Schema(description = "配置状态：DRAFT/FROZEN/DISABLED", example = "DRAFT", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "status 不能为空")
        @Pattern(regexp = "DRAFT|FROZEN|DISABLED", message = "status 须为 DRAFT/FROZEN/DISABLED 之一")
        String status,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "effectiveFrom 不能为空")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效，yyyy-MM-dd）", example = "2027-01-01", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "说明", nullable = true)
        @Size(max = 512, message = "remark 最长 512")
        String remark,

        @Schema(description = "乐观锁版本号：原样携带当前值，冲突返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}
