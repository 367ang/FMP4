package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 子事件更新命令（P4-02BE）：仅所属事件 DRAFT 可编辑；rowVersion 乐观锁（冲突 409）。
 */
@Schema(description = "子事件更新命令")
public record SubEventUpdateRequest(
        @Schema(description = "子事件名称（事件内唯一）", example = "付款单成交-标准", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128 字符")
        String name,

        @Schema(description = "描述", nullable = true)
        @Size(max = 512, message = "description 最长 512 字符")
        String description,

        @Schema(description = "入账基准表主键字段（来源视图列名）", example = "target_id", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "primaryKeyField 不能为空")
        String primaryKeyField,

        @Schema(description = "公司段字段（来源视图列名；一期单组织可空）", nullable = true)
        String companyField,

        @Schema(description = "单据号字段（来源视图列名）", example = "biz_no", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "bizNoField 不能为空")
        String bizNoField,

        @Schema(description = "日期字段（来源视图列名）", example = "trans_date", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "dateField 不能为空")
        String dateField,

        @Schema(description = "显示顺序", example = "10", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "displayOrder 不能为空")
        Integer displayOrder,

        @Schema(description = "乐观锁版本号（前置版本不匹配返回 409）", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}

