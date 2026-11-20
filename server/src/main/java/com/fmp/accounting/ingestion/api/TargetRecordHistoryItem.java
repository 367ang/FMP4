package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 目标穿透 · 处理历史项（P3-W4-09 / issue #13）：{@code target_record_history} 行 +
 * 关联展示字段（数据规则编码/名称经 data_rule；规则发布版本号经 rule_release 快照回查）。
 *
 * <p>历史行 append-only（V19），每行保存本次实际输入的版本与哈希——穿透时间线即按
 * {@code id} 升序（追加顺序）展示。
 */
@Schema(description = "目标处理历史项（实际输入版本/哈希 + 数据规则版本）")
public record TargetRecordHistoryItem(
        @Schema(description = "历史行 ID（append-only 追加顺序）", example = "1") Long id,
        @Schema(description = "操作类型：INSERT 同步链首次写入 / CORRECTION 显式更正",
                example = "INSERT") String operation,
        @Schema(description = "本次操作后的来源版本", example = "1") Integer sourceVersion,
        @Schema(description = "本次输入行哈希（与 interface_line.payload_hash 同源同表达式）") String inputLineHash,
        @Schema(description = "本次执行使用的数据规则发布快照 ID（rule_release，不可变）", example = "1") Long ruleReleaseId,
        @Schema(description = "本次执行使用的数据规则 ID", example = "1") Long dataRuleId,
        @Schema(description = "操作人（同步链缺省 system；更正链为会话用户）", example = "system") String operator,
        @Schema(description = "发生时间") OffsetDateTime createdAt,
        @Schema(description = "数据规则编码（data_rule.code 关联展示）", example = "DR_PAY_ORDER") String dataRuleCode,
        @Schema(description = "数据规则名称", example = "付款单数据规则") String dataRuleName,
        @Schema(description = "规则发布版本号（rule_release.version_no 快照回查）", example = "1") Integer ruleReleaseVersionNo) {
}
