package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * 凭证表状态动作命令（P2-04 补交付/M4 收口）：冻结端点共用，携带乐观锁
 * {@code rowVersion}（冲突 409）；解冻端点因「被会计事件冻结快照引用」的约束语义
 * 未定暂不交付（P5 立项，极简口径）。
 */
@Schema(description = "凭证表状态动作命令（冻结）")
public record VoucherTemplateStatusRequest(
        @Schema(description = "乐观锁版本号：前置版本不匹配返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}
