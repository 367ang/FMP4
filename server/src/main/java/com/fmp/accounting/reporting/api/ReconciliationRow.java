package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 业财对账锚点行（工单 12，概要设计 §9.2 / ADR-0008）：行 = 事件来源范围内的目标记录。
 *
 * <p>行序：锚点行与手工凭证行在服务层合并后按「会计日期降序、来源域（锚点先/手工后）、
 * 业务单号/凭证号」稳定排序再统一分页（跨页无重叠无丢失）。
 * 跳 A（业务值列，接口行 → 目标列）本工单留 {@code null} 占位，由工单 13 填充；
 * 手工凭证行（{@code manualVoucher=true}）归「财务自录」来源域，不做两跳比对。
 */
@Schema(description = "业财对账锚点行")
public record ReconciliationRow(
        @Schema(description = "目标记录 ID", example = "201") Long targetRecordId,
        @Schema(description = "业务单号", example = "PAY20261101001") String bizNo,
        @Schema(description = "会计日期 yyyy-MM-dd", example = "2099-01-15") String accountingDate,
        @Schema(description = "账务状态：NEW/GENERATED/GENERATED_ERROR/REV_GENERATED；"
                + "手工凭证行为 MANUAL_SOURCE（财务自录来源域）", example = "GENERATED") String accountingStatus,
        @Schema(description = "账务状态中文文案（未生成/已记账/生成失败/已红冲/财务自录）", example = "已记账") String accountingStatusLabel,
        @Schema(description = "冲销状态：NONE/REVERSED", example = "NONE") String reversalStatus,
        @Schema(description = "已回滚标记（存在 ROLLED_BACK 凭证时 true，状态列呈现非差异）", example = "false") Boolean rolledBack,
        @Schema(description = "处理说明（完整随行，失败可定位）", nullable = true) String remark,
        @Schema(description = "有效正向凭证号（无正向凭证为 null）", nullable = true) String voucherNo,
        @Schema(description = "有效正向凭证会计日期 yyyy-MM-dd（无正向凭证为 null）", nullable = true) String voucherAccountingDate,
        @Schema(description = "借方发生合计（展示指标，十进制字符串）", example = "100.00") String debitAmount,
        @Schema(description = "贷方发生合计（展示指标，十进制字符串）", example = "100.00") String creditAmount,
        @Schema(description = "净额 = 借方合计 − 贷方合计（展示指标，十进制字符串；红冲后为 0）", example = "0.00") String netAmount,
        @Schema(description = "差异类型项清单（advisory=true 为提示项——不计异常，前端按标志渲染中性灰）") List<ReconciliationDiffItem> diffTypes,
        @Schema(description = "业务值（跳 A 结果，本工单留空占位 null，工单 13 填充）", nullable = true) String businessValue,
        @Schema(description = "锚点值（目标表金额列，十进制字符串；无金额列为 null）", nullable = true) String anchorValue,
        @Schema(description = "账务值（有效正向凭证借方合计，十进制字符串；无正向凭证为 null）", nullable = true) String voucherValue,
        @Schema(description = "手工凭证标记：true 归「财务自录」来源域，不做两跳比对", example = "false") Boolean manualVoucher,
        @Schema(description = "手工凭证录入人（非手工凭证为 null）", nullable = true) String createdBy,
        @Schema(description = "手工凭证复核状态：PENDING/APPROVED/REJECTED（非手工凭证为 null）", nullable = true) String reviewStatus) {
}
