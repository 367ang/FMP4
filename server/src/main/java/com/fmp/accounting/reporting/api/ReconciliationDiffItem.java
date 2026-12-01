package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 对账差异类型项（工单 12 评审收口）：差异类型码 + 后端判定的提示项标志
 * （{@code AMOUNT_RULE_UNSUPPORTED} 为 true——可见、计数、不计异常；颜色语义由前端按本标志渲染，
 * 不再自行按类型映射）。
 */
@Schema(description = "对账差异类型项")
public record ReconciliationDiffItem(
        @Schema(description = "差异类型：TARGET_VOUCHER_MISMATCH/AMOUNT_RULE_UNSUPPORTED/MISSING_VOUCHER/"
                + "DUPLICATE_VOUCHER/REVERSAL_LINK_MISSING/CURRENCY_MISMATCH/UNBALANCED",
                example = "AMOUNT_RULE_UNSUPPORTED") String type,
        @Schema(description = "提示项标志：true 为提示项（不计入异常、中性灰展示）", example = "true") boolean advisory) {
}
