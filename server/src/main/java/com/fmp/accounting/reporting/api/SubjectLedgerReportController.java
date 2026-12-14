package com.fmp.accounting.reporting.api;

import com.fmp.accounting.reporting.service.SubjectLedgerReportService;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.XlsxExportSupport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * 科目明细账查询端点（工单 05，概要设计 §9.1「三级科目 × 会计月汇总行 + 分录抽屉」）：
 * 汇总行（与科目余额表三级行同一口径，勾稽一致）、分录明细（有效凭证，科目穿透第二跳）
 * 与流式 xlsx 导出——与分页同一查询服务同一条件，列与页面一致、方向列输出借/贷/平中文文案。
 *
 * <p>错误返回统一错误体（code/message/details/traceId），月范围越界或颠倒返回 400。
 */
@Tag(name = "reports", description = "查询报表 · 科目明细账")
@RestController
@RequestMapping("/api/v1/reports/subject-ledger")
public class SubjectLedgerReportController {

    private final SubjectLedgerReportService subjectLedgerReportService;
    private final XlsxExportSupport exportSupport;

    public SubjectLedgerReportController(SubjectLedgerReportService subjectLedgerReportService,
                                         XlsxExportSupport exportSupport) {
        this.subjectLedgerReportService = subjectLedgerReportService;
        this.exportSupport = exportSupport;
    }

    @Operation(summary = "科目明细账",
            description = "行 = 三级科目 × 会计月 × 币种（三级科目为最小维度），列含所属一级/二级科目、"
                    + "期初余额（方向 + 绝对金额）、借方发生、贷方发生、期末余额；口径与科目余额表三级行一致"
                    + "（只取 subject_daily_activity 有效凭证投影，期初 = 期间开始前净额累计）；"
                    + "按科目编码、期间排序。期间必填（monthFrom/monthTo 缺失 400 "
                    + "REPORT_QUERY_PERIOD_REQUIRED）、月范围 ≤12 个连续月；越界或颠倒返回 400；"
                    + "分页聚合行超过 fmp.export.max-rows（与导出同一行数口径）返回 422（REPORT_RESULT_TOO_LARGE）。")
    @GetMapping
    public PageResponse<SubjectLedgerRow> subjectLedger(
            @Parameter(description = "期间起点 yyyy-MM（必填）", required = true, example = "2026-01")
            @RequestParam(required = false) String monthFrom,
            @Parameter(description = "期间终点 yyyy-MM（必填）", required = true, example = "2026-01")
            @RequestParam(required = false) String monthTo,
            @Parameter(description = "三级科目编码或前缀过滤", example = "1002.01")
            @RequestParam(required = false) String subjectCode,
            @Parameter(description = "币种过滤", example = "CNY")
            @RequestParam(required = false) String currency,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return subjectLedgerReportService.page(monthFrom, monthTo, subjectCode, currency, page, pageSize);
    }

    @Operation(summary = "科目明细账分录明细",
            description = "某三级科目某月有效凭证（effective_status = EFFECTIVE，未复核/已回滚凭证不出现）的"
                    + "分录行：会计日期、凭证号、摘要（凭证头摘要，缺省回退分录 attrs 的 SUMMARY）、"
                    + "借贷方向、金额（十进制字符串，红冲行为负）、币种、voucherId（穿透到凭证明细抽屉）；"
                    + "按会计日期、凭证号、行号排序，服务端分页。科目穿透 = 余额表三级行 → 明细账 → 分录 → 凭证。")
    @GetMapping("/entries")
    public PageResponse<SubjectLedgerEntryRow> subjectLedgerEntries(
            @Parameter(description = "三级科目编码（精确匹配）", example = "1002.01")
            @RequestParam(required = false) String subjectCode,
            @Parameter(description = "会计月 yyyy-MM", example = "2026-01")
            @RequestParam(required = false) String month,
            @Parameter(description = "币种过滤", example = "CNY")
            @RequestParam(required = false) String currency,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return subjectLedgerReportService.pageEntries(subjectCode, month, currency, page, pageSize);
    }

    @Operation(summary = "科目明细账导出",
            description = "与分页查询同一查询服务、同一筛选条件（月范围 ≤12 个连续月）的流式 xlsx 导出，"
                    + "列与页面一致（科目列输出「编码 名称」、期初/期末拆「方向 + 金额」两列、方向列输出借/贷/平、"
                    + "金额两位小数）；先校验行数上限，超过 fmp.export.max-rows 返回 422 统一错误体"
                    + "（REPORT_EXPORT_TOO_LARGE）；Content-Disposition 文件名含报表名与期间。")
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> exportSubjectLedger(
            @Parameter(description = "期间起点 yyyy-MM（必填）", required = true, example = "2026-01")
            @RequestParam(required = false) String monthFrom,
            @Parameter(description = "期间终点 yyyy-MM（必填）", required = true, example = "2026-01")
            @RequestParam(required = false) String monthTo,
            @Parameter(description = "三级科目编码或前缀过滤", example = "1002.01")
            @RequestParam(required = false) String subjectCode,
            @Parameter(description = "币种过滤", example = "CNY")
            @RequestParam(required = false) String currency) {
        SubjectLedgerExport export = subjectLedgerReportService.exportRows(monthFrom, monthTo, subjectCode, currency);
        exportSupport.checkLimit(export.rows().size(), "REPORT_EXPORT_TOO_LARGE");
        return exportSupport.streamingXlsx(
                "科目明细账_" + export.periodFrom() + "_" + export.periodTo() + ".xlsx",
                out -> subjectLedgerReportService.writeExport(out, export.rows()));
    }
}
