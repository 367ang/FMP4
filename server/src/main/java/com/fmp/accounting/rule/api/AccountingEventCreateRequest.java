package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 会计事件创建命令（P4-02BE）。
 *
 * <p>事件与来源一对一（eventSourceId 为绑定身份，一经创建不可变）；账务字段映射均为来源
 * 视图列名（须从元数据选择，不手输列名）；冲销事件（reverseBaseOriginal=true）须提供
 * forwardEventId 与关联键映射两侧字段；命令携带 requestId 幂等（概要设计 §10.1）。
 */
@Schema(description = "会计事件创建命令")
public record AccountingEventCreateRequest(
        @Schema(description = "会计事件编码，全局唯一", example = "EV-PAY-ORDER", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Size(max = 64, message = "code 最长 64 字符")
        String code,

        @Schema(description = "会计事件名称", example = "付款单成交入账", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128 字符")
        String name,

        @Schema(description = "描述", nullable = true)
        @Size(max = 512, message = "description 最长 512 字符")
        String description,

        @Schema(description = "事件来源 ID（一对一绑定，一经创建不可变）", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "eventSourceId 不能为空")
        Long eventSourceId,

        @Schema(description = "入账日期字段（来源视图列名，凭证会计日期取值来源）", example = "trans_date", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "accountingDateField 不能为空")
        String accountingDateField,

        @Schema(description = "入账状态字段（来源视图列名，如 accounting_status）", example = "accounting_status", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "accountingStatusField 不能为空")
        String accountingStatusField,

        @Schema(description = "账务信息字段（来源视图列名，如 remark）", example = "remark", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "remarkField 不能为空")
        String remarkField,

        @Schema(description = "单据编码字段（来源视图列名，如 biz_no）", example = "biz_no", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "bizNoField 不能为空")
        String bizNoField,

        @Schema(description = "基于原单冲销（true=冲销事件，不配置分类/分录规则；缺省 false）", example = "false", nullable = true)
        Boolean reverseBaseOriginal,

        @Schema(description = "正向事件引用（冲销事件必填，须存在且已冻结且非冲销事件）", example = "1", nullable = true)
        Long forwardEventId,

        @Schema(description = "关联键 B 侧字段（冲销事件自身来源视图列，如 order_no）", example = "order_no", nullable = true)
        String reverseKeyBField,

        @Schema(description = "关联键 A 侧字段（正向事件来源视图列，如 biz_no）", example = "biz_no", nullable = true)
        String reverseKeyAField,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "effectiveFrom 不能为空")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效，yyyy-MM-dd）", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "创建幂等 ID", example = "f47ac10b-58cc-4372-a567-0e02b2c3d479", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "requestId 不能为空")
        String requestId) {
}

