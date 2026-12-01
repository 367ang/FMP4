package com.fmp.accounting.posting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 凭证附件视图（凭证明细内的附件回显，来自 audit 附件服务）。
 */
@Schema(description = "凭证附件")
public record VoucherAttachmentView(
        @Schema(description = "附件 ID", example = "3") Long attachmentId,
        @Schema(description = "文件名", example = "发票.pdf") String fileName,
        @Schema(description = "字节数", example = "2048") Long sizeBytes) {
}
