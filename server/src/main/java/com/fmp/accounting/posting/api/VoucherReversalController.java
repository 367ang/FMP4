package com.fmp.accounting.posting.api;

import com.fmp.accounting.posting.domain.ReversalCommand;
import com.fmp.accounting.posting.domain.ReversalResult;
import com.fmp.accounting.posting.service.VoucherReversalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 凭证红冲端点（P4-10；概要设计 §6.5）——人工红冲命令。
 *
 * <p>与冲销事件数据驱动路径共用统一冲销服务（ADR-0005）；同一原凭证仅一张有效红冲，
 * 人工与数据驱动先到先得，竞争失败返回 409。危险动作：调用方前端须二次确认并展示影响范围。
 */
@Tag(name = "vouchers", description = "账务处理 · 凭证")
@RestController
@RequestMapping("/api/v1/vouchers")
@Validated
public class VoucherReversalController {

    private final VoucherReversalService voucherReversalService;

    public VoucherReversalController(VoucherReversalService voucherReversalService) {
        this.voucherReversalService = voucherReversalService;
    }

    @Operation(summary = "人工红冲",
            description = "对有效、未被冲销的 NORMAL 凭证发起红冲：复制原凭证取反生成冲销凭证（立即生效并写负向投影），"
                    + "同一事务完成原冲互链、目标记录 REV_GENERATED + reversal_date 联动与审计留痕。"
                    + "已被冲销/非有效/冲销凭证再次红冲返回 409；红冲日期落取消事实发生期间，跨月不改写原月事实。")
    @PostMapping("/{id}/reversals")
    @ResponseStatus(HttpStatus.CREATED)
    public ReversalResult reverse(
            @Parameter(description = "原凭证 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody VoucherReversalRequest request) {
        return voucherReversalService.reverse(new ReversalCommand(
                id, request.reversalDate(), request.operator(), request.requestId(), null, null, null));
    }
}
