package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * 数据规则发布动作命令（P3-06）：{@code operator} 为空时按 {@code system} 处理
 * （与接口发布/rule 快照口径一致）。
 */
@Schema(description = "数据规则发布动作命令")
public record DataRuleActionRequest(
        @Schema(description = "操作人（空按 system 处理）", example = "zhangsan")
        @Size(max = 64, message = "operator 最长 64")
        String operator) {
}
