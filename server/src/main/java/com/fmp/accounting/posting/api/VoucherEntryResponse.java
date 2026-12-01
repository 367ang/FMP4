package com.fmp.accounting.posting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 分录行响应（GET /api/v1/vouchers/{id}/entries 列表项）：科目快照/方向/金额/币种
 * 与凭证表动态字段。
 *
 * <p>金额为十进制字符串（红线 1）；红冲行金额为负。
 */
@Schema(description = "凭证分录行")
public record VoucherEntryResponse(
        @Schema(description = "行号（从 1 起）", example = "1") Integer lineNo,
        @Schema(description = "科目 ID 快照", example = "12") Long subjectId,
        @Schema(description = "科目编码快照", example = "1002") String subjectCode,
        @Schema(description = "科目名称快照", example = "银行存款") String subjectName,
        @Schema(description = "借贷方向：DEBIT/CREDIT", example = "DEBIT") String direction,
        @Schema(description = "金额（十进制字符串，红冲行为负）", example = "100.00") String amount,
        @Schema(description = "币种", example = "CNY") String currency,
        @Schema(description = "凭证表动态字段（JSON 字符串，键 = field_code）", nullable = true) String attrs) {
}
