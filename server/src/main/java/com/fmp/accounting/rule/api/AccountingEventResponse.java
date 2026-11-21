package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 会计事件响应（P4-02BE）：对应 {@code accounting_event} 一行 + 子事件行。
 */
@Schema(description = "会计事件")
public record AccountingEventResponse(
        @Schema(description = "主键（执行批/分类/分录按 eventId 引用）", example = "1")
        Long id,

        @Schema(description = "编码，全局唯一", example = "EV-PAY-ORDER")
        String code,

        @Schema(description = "名称", example = "付款单成交入账")
        String name,

        @Schema(description = "描述", nullable = true)
        String description,

        @Schema(description = "事件来源 ID（一对一绑定身份，一经创建不可变）", example = "1")
        Long eventSourceId,

        @Schema(description = "入账日期字段（来源视图列名）", example = "trans_date")
        String accountingDateField,

        @Schema(description = "入账状态字段（来源视图列名）", example = "accounting_status")
        String accountingStatusField,

        @Schema(description = "账务信息字段（来源视图列名）", example = "remark")
        String remarkField,

        @Schema(description = "单据编码字段（来源视图列名）", example = "biz_no")
        String bizNoField,

        @Schema(description = "基于原单冲销（true=冲销事件，不配置分类/分录规则）", example = "false")
        Boolean reverseBaseOriginal,

        @Schema(description = "正向事件引用（冲销事件）", nullable = true)
        Long forwardEventId,

        @Schema(description = "关联键 B 侧字段", nullable = true)
        String reverseKeyBField,

        @Schema(description = "关联键 A 侧字段", nullable = true)
        String reverseKeyAField,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效）", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "状态：DRAFT/FROZEN/DISABLED", example = "DRAFT")
        String status,

        @Schema(description = "乐观锁版本号", example = "0")
        Long rowVersion,

        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-22T10:00:00+08:00")
        OffsetDateTime createdAt,

        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-22T10:00:00+08:00")
        OffsetDateTime updatedAt,

        @Schema(description = "子事件列表（随事件整体冻结）")
        List<SubEventResponse> subEvents) {
}

