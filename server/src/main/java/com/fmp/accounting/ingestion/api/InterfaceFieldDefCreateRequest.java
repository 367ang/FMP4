package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 接口字段行创建命令（P3-05）。
 */
@Schema(description = "接口字段行创建命令")
public record InterfaceFieldDefCreateRequest(
        @Schema(description = "字段编码（同接口内唯一，供报文字段与业务唯一键组合引用）", example = "bizNo", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "fieldCode 不能为空")
        @Size(max = 64, message = "fieldCode 最长 64")
        String fieldCode,

        @Schema(description = "字段名称（业务口径含义）", example = "业务单号", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "fieldName 不能为空")
        @Size(max = 128, message = "fieldName 最长 128")
        String fieldName,

        @Schema(description = "头/行范围：HEADER（头信息）/ LINE（行信息）", example = "LINE", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "scope 不能为空")
        @Pattern(regexp = "HEADER|LINE", message = "scope 须为 HEADER/LINE 之一")
        String scope,

        @Schema(description = "值类型：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN", example = "CHAR", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "fieldType 不能为空")
        @Pattern(regexp = "CHAR|NUMBER|DECIMAL|DATE|BOOLEAN", message = "fieldType 须为 CHAR/NUMBER/DECIMAL/DATE/BOOLEAN 之一")
        String fieldType,

        @Schema(description = "是否必输，缺省 false", example = "true")
        Boolean required,

        @Schema(description = "字段长度（仅 CHAR/NUMBER 有意义）", example = "64", nullable = true)
        Integer length,

        @Schema(description = "小数位数（仅 DECIMAL 有意义）", example = "2", nullable = true)
        Integer precision,

        @Schema(description = "枚举值集编码（引用 value_set.code，仅 CHAR 类型可配置）", example = "PAY_DIRECTION", nullable = true)
        @Size(max = 64, message = "valueSetCode 最长 64")
        String valueSetCode,

        @Schema(description = "是否参与业务唯一键（source_record_key 组合），缺省 false", example = "true")
        Boolean uniqueKeyFlag,

        @Schema(description = "业务唯一键序号：参与组合时按升序拼接（1 起），不参与时须为空", example = "1", nullable = true)
        Integer uniqueKeyOrder,

        @Schema(description = "显示顺序，缺省 0", example = "10")
        Integer displayOrder,

        @Schema(description = "请求幂等 ID：同一 requestId 重复提交返回首次创建结果", example = "req-20261118-0002", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "requestId 不能为空")
        @Size(max = 64, message = "requestId 最长 64")
        String requestId) {
}
