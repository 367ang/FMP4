package com.fmp.accounting.posting.api;

import com.fmp.accounting.posting.service.VoucherQueryService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.ListSortSupport;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.XlsxExportSupport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.LocalDate;
import java.util.List;

/**
 * 凭证查询端点（P4-12；P5-06 契约收紧为显式 DTO 并新增导出）：列表（凭证号/日期/来源/三态/冲销标识）
 * + 分录明细 + 冲销双向穿透；导出与分页同一查询服务同条件（口径一致，§10.3 导出端点归属）。
 * 展示口径（前端）：红冲/回滚状态中性灰 StatusTag、负数金额红字；错误展示完整 remark 与 traceId。
 */
@Tag(name = "vouchers", description = "账务处理 · 凭证查询")
@RestController
@RequestMapping("/api/v1/vouchers")
public class VoucherQueryController {

    /** 凭证列表可排序字段白名单（{@code GET /api/v1/vouchers}） */
    static final List<String> VOUCHER_SORT_FIELDS = List.of(
            "voucherNo", "accountingDate", "sourceType", "reviewStatus", "effectiveStatus", "entryKind");

    private final VoucherQueryService voucherQueryService;
    private final XlsxExportSupport exportSupport;

    public VoucherQueryController(VoucherQueryService voucherQueryService,
                                  XlsxExportSupport exportSupport) {
        this.voucherQueryService = voucherQueryService;
        this.exportSupport = exportSupport;
    }

    @Operation(summary = "凭证列表",
            description = "服务端分页（page 从 1 起）；筛选：凭证号/日期范围（跨度最多 31 天）/来源类型/"
                    + "凭证种类/三态；系统与手工凭证以 sourceType 区分；红冲/回滚状态为查询层展示口径。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认会计日期倒序。")
    @GetMapping
    public PageResponse<VoucherListResponse> page(
            @RequestParam(value = "voucherNo", required = false) String voucherNo,
            @RequestParam(value = "dateFrom", required = false) LocalDate dateFrom,
            @RequestParam(value = "dateTo", required = false) LocalDate dateTo,
            @RequestParam(value = "sourceType", required = false) String sourceType,
            @RequestParam(value = "entryKind", required = false) String entryKind,
            @RequestParam(value = "reviewStatus", required = false) String reviewStatus,
            @RequestParam(value = "effectiveStatus", required = false) String effectiveStatus,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：voucherNo/accountingDate/sourceType/"
                    + "reviewStatus/effectiveStatus/entryKind；只传 sortField 默认升序，全空 = 默认会计日期倒序",
                    schema = @Schema(allowableValues = {"voucherNo", "accountingDate", "sourceType",
                            "reviewStatus", "effectiveStatus", "entryKind"}))
            @RequestParam(value = "sortField", required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(value = "sortOrder", required = false) String sortOrder,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, VOUCHER_SORT_FIELDS,
                "POST_SORT_FIELD_INVALID", "POST_SORT_ORDER_INVALID");
        return voucherQueryService.page(voucherNo, dateFrom, dateTo, sourceType, entryKind,
                reviewStatus, effectiveStatus, sort.sortField(), sort.sortOrder(), page, pageSize);
    }

    @Operation(summary = "凭证明细",
            description = "凭证头全量（三态/冲销标识）+ 冲销双向穿透：冲销凭证返回 originalVoucherNo，"
                    + "原凭证返回 reversalVoucherNo（有效红冲）。")
    @GetMapping("/{id}")
    public VoucherDetailResponse detail(@PathVariable("id") Long id) {
        return voucherQueryService.detail(id);
    }

    @Operation(summary = "分录明细",
            description = "科目编码/名称快照、借贷方向、金额（十进制字符串，红冲行为负）、币种与凭证表动态字段。")
    @GetMapping("/{id}/entries")
    public List<VoucherEntryResponse> entries(@PathVariable("id") Long id) {
        return voucherQueryService.entries(id);
    }

    @Operation(summary = "凭证列表导出",
            description = "与列表同一查询服务、同一筛选条件（跨度最多 31 天）的流式 xlsx 导出；"
                    + "先 COUNT 校验上限，超过 fmp.export.max-rows 返回 422 统一错误体。")
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(
            @RequestParam(value = "voucherNo", required = false) String voucherNo,
            @RequestParam(value = "dateFrom", required = false) LocalDate dateFrom,
            @RequestParam(value = "dateTo", required = false) LocalDate dateTo,
            @RequestParam(value = "sourceType", required = false) String sourceType,
            @RequestParam(value = "entryKind", required = false) String entryKind,
            @RequestParam(value = "reviewStatus", required = false) String reviewStatus,
            @RequestParam(value = "effectiveStatus", required = false) String effectiveStatus) {
        long total = voucherQueryService.countExport(voucherNo, dateFrom, dateTo, sourceType,
                entryKind, reviewStatus, effectiveStatus);
        exportSupport.checkLimit(total, "POST_EXPORT_TOO_LARGE");
        return exportSupport.streamingXlsx("凭证列表导出.xlsx", out -> voucherQueryService.exportList(
                voucherNo, dateFrom, dateTo, sourceType, entryKind, reviewStatus, effectiveStatus, out));
    }

    @Operation(summary = "单张凭证分录导出",
            description = "凭证明细抽屉的单张凭证分录导出；列与在线分录明细一致。")
    @GetMapping("/{id}/entries/export")
    public ResponseEntity<StreamingResponseBody> exportEntries(@PathVariable("id") Long id) {
        long total = voucherQueryService.countEntries(id);
        exportSupport.checkLimit(total, "POST_EXPORT_TOO_LARGE");
        return exportSupport.streamingXlsx("凭证明细_" + id + ".xlsx",
                out -> voucherQueryService.exportEntries(id, out));
    }
}
