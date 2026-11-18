package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 配置模板字段行（P3-07）：导出/导入共用的字段行结构，
 * 与发布 content_json 的 fields[] 行结构一致（shared/support/CanonicalJson 单源序列化）。
 */
@Schema(description = "配置模板字段行")
public record InterfaceTemplateField(
        @Schema(description = "字段编码（同接口内唯一）", example = "bizNo", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "fieldCode 不能为空")
        @Size(max = 64, message = "fieldCode 最长 64")
        String fieldCode,

        @Schema(description = "字段名称", example = "业务单号", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "fieldName 不能为空")
        @Size(max = 128, message = "fieldName 最长 128")
        String fieldName,

        @Schema(description = "头/行范围：HEADER/LINE", example = "LINE", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "scope 不能为空")
        @Pattern(regexp = "HEADER|LINE", message = "scope 须为 HEADER/LINE 之一")
        String scope,

        @Schema(description = "值类型：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN", example = "CHAR", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "fieldType 不能为空")
        @Pattern(regexp = "CHAR|NUMBER|DECIMAL|DATE|BOOLEAN", message = "fieldType 须为 CHAR/NUMBER/DECIMAL/DATE/BOOLEAN 之一")
        String fieldType,

        @Schema(description = "是否必输", example = "true")
        Boolean required,

        @Schema(description = "字段长度（仅 CHAR/NUMBER）", example = "64", nullable = true)
        Integer length,

        @Schema(description = "小数位数（仅 DECIMAL）", example = "2", nullable = true)
        Integer precision,

        @Schema(description = "枚举值集编码（引用 value_set.code，仅 CHAR）", example = "PAY_DIRECTION", nullable = true)
        @Size(max = 64, message = "valueSetCode 最长 64")
        String valueSetCode,

        @Schema(description = "是否参与业务唯一键", example = "true")
        Boolean uniqueKeyFlag,

        @Schema(description = "业务唯一键序号（1 起，不参与时为空）", example = "1", nullable = true)
        Integer uniqueKeyOrder,

        @Schema(description = "显示顺序", example = "10")
        Integer displayOrder) {
}
