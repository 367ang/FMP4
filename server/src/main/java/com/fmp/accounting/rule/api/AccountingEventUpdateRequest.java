package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 会计事件更新命令（P4-02BE）：仅 DRAFT 可编辑；eventSourceId 为绑定身份不在更新范围；
 * rowVersion 乐观锁（冲突 409）。
 */
@Schema(description = "会计事件更新命令")
public record AccountingEventUpdateRequest(
        @Schema(description = "会计事件名称", example = "付款单成交入账", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128 字符")
        String name,

        @Schema(description = "描述", nullable = true)
        @Size(max = 512, message = "description 最长 512 字符")
        String description,

        @Schema(description = "入账日期字段（来源视图列名）", example = "trans_date", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "accountingDateField 不能为空")
        String accountingDateField,

        @Schema(description = "入账状态字段（来源视图列名）", example = "accounting_status", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "accountingStatusField 不能为空")
        String accountingStatusField,

        @Schema(description = "账务信息字段（来源视图列名）", example = "remark", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "remarkField 不能为空")
        String remarkField,

        @Schema(description = "单据编码字段（来源视图列名）", example = "biz_no", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "bizNoField 不能为空")
        String bizNoField,

        @Schema(description = "基于原单冲销", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "reverseBaseOriginal 不能为空")
        Boolean reverseBaseOriginal,

        @Schema(description = "正向事件引用（冲销事件必填）", nullable = true)
        Long forwardEventId,

        @Schema(description = "关联键 B 侧字段", nullable = true)
        String reverseKeyBField,

        @Schema(description = "关联键 A 侧字段", nullable = true)
        String reverseKeyAField,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "effectiveFrom 不能为空")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效）", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "乐观锁版本号（前置版本不匹配返回 409）", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}

