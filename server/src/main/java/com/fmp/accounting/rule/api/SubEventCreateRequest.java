package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 子事件创建命令（P4-02BE）：字段映射均为来源视图列名（须从元数据选择）；
 * 公司段一期单组织可空（二期多组织启用后收紧必填）。
 */
@Schema(description = "子事件创建命令")
public record SubEventCreateRequest(
        @Schema(description = "子事件名称（事件内唯一）", example = "付款单成交-标准", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128 字符")
        String name,

        @Schema(description = "描述", nullable = true)
        @Size(max = 512, message = "description 最长 512 字符")
        String description,

        @Schema(description = "入账基准表主键字段（来源视图列名，如 target_id）", example = "target_id", requiredMode = Schema.RequiredMode.REQUIRED)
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

        @Schema(description = "显示顺序，缺省 0", example = "10", nullable = true)
        Integer displayOrder) {
}

