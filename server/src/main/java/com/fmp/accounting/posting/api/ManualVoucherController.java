package com.fmp.accounting.posting.api;

import com.fmp.accounting.posting.service.ManualVoucherService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 手工凭证端点（P4-11；概要设计 §6.6）：保存（不平拒绝，PENDING+INACTIVE 可查不进汇总）、
 * 编辑重提、复核通过（同事务原子生效 + 投影）、驳回（仅复核状态）。
 */
@Tag(name = "vouchers", description = "账务处理 · 凭证")
@RestController
@RequestMapping("/api/v1/vouchers")
@Validated
public class ManualVoucherController {

    private final ManualVoucherService manualVoucherService;

    public ManualVoucherController(ManualVoucherService manualVoucherService) {
        this.manualVoucherService = manualVoucherService;
    }

    // ------------------------------------------------------------- 请求/响应模型

    /** 手工凭证分录行（金额十进制字符串，红线 1；extraAttrs 为凭证表非保留动态字段） */
    public record ManualLineRequest(
            @jakarta.validation.constraints.NotBlank String subjectCode,
            @jakarta.validation.constraints.NotBlank String direction,
            @Schema(type = "string", description = "金额（十进制字符串，NUMERIC(28,2)，恒正，方向由 direction 承载）")
            @NotNull BigDecimal amount,
            String summary,
            Map<String, String> extraAttrs) {
    }

    public record ManualVoucherSaveRequest(
            @NotNull Long voucherTemplateId,
            @NotNull LocalDate accountingDate,
            @NotBlank String summary,
            String currency,
            @NotNull List<ManualLineRequest> lines,
            List<Long> attachmentIds,
            @NotBlank String requestId) {
    }

    public record ManualVoucherResponse(Long voucherId, String voucherNo, String reviewStatus) {
    }

    /** 操作者身份：从安全上下文当前认证用户派生（会话口径，防伪造操作者，lead 2026-11-22 裁决） */
    private static String currentUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null ? null : authentication.getName();
    }

    public record ReviewApproveRequest(@NotBlank String operator, String requestId) {
    }

    public record ReviewRejectRequest(@NotBlank String reason, @NotBlank String operator, String requestId) {
    }

    // ------------------------------------------------------------- 端点

    @Operation(summary = "保存手工凭证",
            description = "按凭证表定义逐字段校验 + 借贷平衡（不平整单拒绝「账务不平，保存失败！」）；"
                    + "保存后 PENDING + INACTIVE（可查不进汇总，红线 2）；MAN 族独立编号；"
                    + "临时附件随本事务确认绑定。")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ManualVoucherResponse save(@Valid @RequestBody ManualVoucherSaveRequest request) {
        var command = new ManualVoucherService.ManualVoucherCommand(
                request.voucherTemplateId(), request.accountingDate(), request.summary(),
                request.currency(),
                request.lines().stream().map(l -> new ManualVoucherService.ManualLineCommand(
                        l.subjectCode(), l.direction(), l.amount(), l.summary(), l.extraAttrs()))
                        .toList(),
                request.attachmentIds(), request.requestId(), currentUser());
        var result = manualVoucherService.save(command);
        return new ManualVoucherResponse(result.voucherId(), result.voucherNo(), "PENDING");
    }

    @Operation(summary = "编辑手工凭证并重提",
            description = "仅 PENDING/REJECTED 未生效手工凭证可编辑（已生效只能红冲/回滚）；"
                    + "同事务替换分录并复位 PENDING、清驳回原因。")
    @PutMapping("/{id}")
    public ManualVoucherResponse edit(@PathVariable("id") Long id,
                                     @Valid @RequestBody ManualVoucherSaveRequest request) {
        var command = new ManualVoucherService.ManualVoucherCommand(
                request.voucherTemplateId(), request.accountingDate(), request.summary(),
                request.currency(),
                request.lines().stream().map(l -> new ManualVoucherService.ManualLineCommand(
                        l.subjectCode(), l.direction(), l.amount(), l.summary(), l.extraAttrs()))
                        .toList(),
                request.attachmentIds(), request.requestId(), currentUser());
        var result = manualVoucherService.edit(id, command);
        return new ManualVoucherResponse(result.voucherId(), result.voucherNo(), "PENDING");
    }

    @Operation(summary = "复核通过",
            description = "同一事务：PENDING→APPROVED + INACTIVE→EFFECTIVE（CAS：凭证版本 + 前置状态）"
                    + "+ 投影 APPLY（projection_ledger 幂等，通过只应用一次）；并发复核只有一方成功。")
    @PostMapping("/{id}/review-approve")
    public Map<String, Object> approve(@PathVariable("id") Long id,
                                       @Valid @RequestBody ReviewApproveRequest request) {
        manualVoucherService.approve(id, request.operator(), request.requestId());
        return Map.of("voucherId", id, "reviewStatus", "APPROVED", "effectiveStatus", "EFFECTIVE");
    }

    @Operation(summary = "驳回",
            description = "仅改复核状态 PENDING→REJECTED 并记录驳回原因（不产生投影）；可编辑后重提。")
    @PostMapping("/{id}/review-reject")
    public Map<String, Object> reject(@PathVariable("id") Long id,
                                      @Valid @RequestBody ReviewRejectRequest request) {
        manualVoucherService.reject(id, request.reason(), request.operator(), request.requestId());
        return Map.of("voucherId", id, "reviewStatus", "REJECTED", "rejectReason", request.reason());
    }
}
