package com.fmp.accounting.posting.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 凭证明细响应（GET /api/v1/vouchers/{id}）：凭证头全量（三态/冲销标识）
 * + 冲销双向穿透 + 手工凭证扩展（凭证表引用/驳回原因/币种/附件）。
 *
 * <p>JSON 键保持 P4-12 的 camelCase（显式类型化，不改名）；穿透字段
 * {@code originalVoucherId/originalVoucherNo/reversalVoucherNo} 不适用时为 null。
 */
@Schema(description = "凭证明细")
public record VoucherDetailResponse(
        @Schema(description = "凭证主键", example = "101") Long id,
        @Schema(description = "凭证号", example = "SYS-20990101-0001") String voucherNo,
        @Schema(description = "凭证族：SYS/MAN", example = "SYS") String voucherFamily,
        @Schema(description = "会计日期（yyyy-MM-dd）", example = "2099-01-15") String accountingDate,
        @Schema(description = "来源类型：SYSTEM/MANUAL", example = "SYSTEM") String sourceType,
        @Schema(description = "复核状态：NOT_REQUIRED/PENDING/APPROVED/REJECTED", example = "NOT_REQUIRED") String reviewStatus,
        @Schema(description = "生效状态：INACTIVE/EFFECTIVE/ROLLED_BACK", example = "EFFECTIVE") String effectiveStatus,
        @Schema(description = "冲销状态：NONE/REVERSED", example = "NONE") String reversalStatus,
        @Schema(description = "凭证种类：NORMAL/REVERSAL", example = "NORMAL") String entryKind,
        @Schema(description = "摘要", nullable = true) String summary,
        @Schema(description = "生成批次 ID", nullable = true) Long batchId,
        @Schema(description = "乐观锁版本号", example = "0") Long rowVersion,
        @Schema(description = "冲销穿透：原凭证 ID（冲销凭证才有）", nullable = true) Long originalVoucherId,
        @Schema(description = "冲销穿透：原凭证号（冲销凭证才有）", nullable = true) String originalVoucherNo,
        @Schema(description = "冲销穿透：有效红冲凭证号（原凭证才有）", nullable = true) String reversalVoucherNo,
        @Schema(description = "凭证表 ID（手工凭证）", nullable = true) Long voucherTemplateId,
        @Schema(description = "驳回原因（手工凭证）", nullable = true) String rejectReason,
        @Schema(description = "币种（取首条分录）", nullable = true) String currency,
        @Schema(description = "附件列表") List<VoucherAttachmentView> attachments) {
}
