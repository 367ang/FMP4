package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 子事件响应（P4-02BE）：对应 {@code sub_event} 一行。
 */
@Schema(description = "会计子事件")
public record SubEventResponse(
        @Schema(description = "主键（会计分类按 subEventId 绑定，包 03；保存后绑定不可更改）", example = "1")
        Long id,

        @Schema(description = "所属会计事件 ID", example = "1")
        Long accountingEventId,

        @Schema(description = "子事件名称（事件内唯一）", example = "付款单成交-标准")
        String name,

        @Schema(description = "描述", nullable = true)
        String description,

        @Schema(description = "入账基准表主键字段（来源视图列名）", example = "target_id")
        String primaryKeyField,

        @Schema(description = "公司段字段（一期单组织可空）", nullable = true)
        String companyField,

        @Schema(description = "单据号字段（来源视图列名）", example = "biz_no")
        String bizNoField,

        @Schema(description = "日期字段（来源视图列名）", example = "trans_date")
        String dateField,

        @Schema(description = "显示顺序", example = "10")
        Integer displayOrder,

        @Schema(description = "乐观锁版本号", example = "0")
        Long rowVersion,

        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-22T10:00:00+08:00")
        OffsetDateTime createdAt,

        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-22T10:00:00+08:00")
        OffsetDateTime updatedAt) {
}

