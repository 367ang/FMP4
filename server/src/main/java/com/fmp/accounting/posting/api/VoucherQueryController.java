package com.fmp.accounting.posting.api;

import com.fmp.accounting.posting.service.VoucherQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

/**
 * 凭证查询端点（P4-12）：列表（凭证号/日期/来源/三态/冲销标识）+ 分录明细 + 冲销双向穿透。
 * 展示口径（前端）：红冲/回滚状态中性灰 StatusTag、负数金额红字；错误展示完整 remark 与 traceId。
 */
@Tag(name = "vouchers", description = "账务处理 · 凭证查询")
@RestController
@RequestMapping("/api/v1/vouchers")
public class VoucherQueryController {

    private final VoucherQueryService voucherQueryService;

    public VoucherQueryController(VoucherQueryService voucherQueryService) {
        this.voucherQueryService = voucherQueryService;
    }

    @Operation(summary = "凭证列表",
            description = "服务端分页（page 从 1 起）；筛选：凭证号/日期范围（跨度最多 31 天）/来源类型/"
                    + "凭证种类/三态；系统与手工凭证以 sourceType 区分；红冲/回滚状态为查询层展示口径。")
    @GetMapping
    public Map<String, Object> page(
            @RequestParam(value = "voucherNo", required = false) String voucherNo,
            @RequestParam(value = "dateFrom", required = false) LocalDate dateFrom,
            @RequestParam(value = "dateTo", required = false) LocalDate dateTo,
            @RequestParam(value = "sourceType", required = false) String sourceType,
            @RequestParam(value = "entryKind", required = false) String entryKind,
            @RequestParam(value = "reviewStatus", required = false) String reviewStatus,
            @RequestParam(value = "effectiveStatus", required = false) String effectiveStatus,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        return voucherQueryService.page(voucherNo, dateFrom, dateTo, sourceType, entryKind,
                reviewStatus, effectiveStatus, page, pageSize);
    }

    @Operation(summary = "凭证明细",
            description = "凭证头全量（三态/冲销标识）+ 冲销双向穿透：冲销凭证返回 originalVoucherNo，"
                    + "原凭证返回 reversalVoucherNo（有效红冲）。")
    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable("id") Long id) {
        return voucherQueryService.detail(id);
    }

    @Operation(summary = "分录明细",
            description = "科目编码/名称快照、借贷方向、金额（十进制字符串，红冲行为负）、币种与凭证表动态字段。")
    @GetMapping("/{id}/entries")
    public Object entries(@PathVariable("id") Long id) {
        return voucherQueryService.entries(id);
    }
}
