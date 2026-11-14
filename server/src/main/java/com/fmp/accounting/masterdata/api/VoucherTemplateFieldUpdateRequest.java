package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 凭证表字段行更新命令（P2-04）：更新携带 {@code rowVersion} 做乐观锁，冲突 409（概要设计 §10.1）。
 */
@Schema(description = "凭证表字段行更新命令")
public record VoucherTemplateFieldUpdateRequest(
        @Schema(description = "字段编码（通用字段，如 VALUE1，同凭证表内唯一）", example = "VALUE1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "fieldCode 不能为空")
        @Size(max = 64, message = "fieldCode 最长 64")
        String fieldCode,

        @Schema(description = "字段名称（财务口径含义）", example = "金额", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "fieldName 不能为空")
        @Size(max = 128, message = "fieldName 最长 128")
        String fieldName,

        @Schema(description = "值类型：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN", example = "DECIMAL", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "fieldType 不能为空")
        @Pattern(regexp = "CHAR|NUMBER|DECIMAL|DATE|BOOLEAN", message = "fieldType 须为 CHAR/NUMBER/DECIMAL/DATE/BOOLEAN 之一")
        String fieldType,

        @Schema(description = "是否必输，缺省 false", example = "true")
        Boolean required,

        @Schema(description = "字段长度（仅 CHAR 有意义）", example = "150", nullable = true)
        Integer length,

        @Schema(description = "小数位数（仅 DECIMAL 有意义）", example = "2", nullable = true)
        Integer precision,

        @Schema(description = "汇总方式：如 SUM（累加）/ NONE（分组/不汇总）", example = "SUM", nullable = true)
        @Size(max = 16, message = "summaryMethod 最长 16")
        String summaryMethod,

        @Schema(description = "反冲标识（逆向账取相反数），缺省 false", example = "false")
        Boolean reversalFlag,

        @Schema(description = "显示顺序", example = "10")
        Integer displayOrder,

        @Schema(description = "乐观锁版本号：原样携带当前值，冲突返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}
