package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 数据规则更新命令（P3-06）：更新携带 {@code rowVersion} 做乐观锁，冲突 409（概要设计 §10.1）。
 *
 * <p>绑定身份（interfaceId/targetType）不在本命令中：一经创建不可变，调整须经发布新版本表达。
 */
@Schema(description = "数据规则更新命令")
public record DataRuleUpdateRequest(
        @Schema(description = "数据规则编码（大写字母/数字/下划线，全局唯一）", example = "PAY_ORDER_RULE", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Pattern(regexp = "^[A-Z][A-Z0-9_]{0,63}$", message = "code 须为大写字母开头的字母数字下划线，最长 64")
        String code,

        @Schema(description = "数据规则名称", example = "付款单数据规则", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "描述（补充性说明）", nullable = true)
        @Size(max = 512, message = "description 最长 512")
        String description,

        @Schema(description = "记录级筛选门控条件组 ID（可空=不过滤，可经新版本调整）", example = "1", nullable = true)
        Long filterGroupId,

        @Schema(description = "记录级插入/更新方式：目标已有同键记录且状态为 NEW 时是否按规则更新", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "updateExisting 不能为空")
        Boolean updateExisting,

        @Schema(description = "乐观锁版本号：原样携带当前值，冲突返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}
