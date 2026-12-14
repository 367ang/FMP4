package com.fmp.accounting.reporting.api;

import com.fmp.accounting.reporting.service.SubjectBalanceReportService;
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
 * 报表查询端点（工单 03 tracer；工单 04 增科目余额表导出）：科目余额表（服务端分页、只读）
 * 与其流式 xlsx 导出——与分页同一查询服务同一条件（行已在内存，无需 keyset），
 * 列与页面一致、方向列输出借/贷/平中文文案（§10.3 导出端点归属）。
 *
 * <p>展示口径（概要设计 §9.1）：期初/期末余额以「方向（DEBIT/CREDIT/ZERO）+ 绝对金额」展示；
 * 错误返回统一错误体（code/message/details/traceId），越界或颠倒范围返回 400。
 */
@Tag(name = "reports", description = "查询报表 · 科目余额表")
@RestController
@RequestMapping("/api/v1/reports")
public class SubjectBalanceReportController {

    private final SubjectBalanceReportService subjectBalanceReportService;
    private final XlsxExportSupport exportSupport;

    public SubjectBalanceReportController(SubjectBalanceReportService subjectBalanceReportService,
                                          XlsxExportSupport exportSupport) {
        this.subjectBalanceReportService = subjectBalanceReportService;
        this.exportSupport = exportSupport;
    }

    @Operation(summary = "科目余额表",
            description = "行 = 科目 × 期间 × 币种；一/二级行 = 末级后代科目之和；期初 = 期间开始前净额累计、"
                    + "期末 = 期初 + 本期净额（净额>0 借、<0 贷、=0 平，余额以方向 + 绝对金额展示）；"
                    + "日/月同一科目日发生来源；按币种分行、一期不折算。"
                    + "期间必填（from/to 缺失 400 REPORT_QUERY_PERIOD_REQUIRED）、日维度范围 ≤31 天、"
                    + "月维度 ≤12 个连续月；越界或颠倒返回 400。")
    @GetMapping("/subject-balances")
    public PageResponse<SubjectBalanceRow> subjectBalances(
            @Parameter(description = "维度：DAY 日 / MONTH 月，缺省 MONTH", example = "MONTH")
            @RequestParam(required = false) String dimension,
            @Parameter(description = "期间起点：日 yyyy-MM-dd、月 yyyy-MM（必填）", required = true, example = "2026-01")
            @RequestParam(required = false) String from,
            @Parameter(description = "期间终点：日 yyyy-MM-dd、月 yyyy-MM（必填）", required = true, example = "2026-01")
            @RequestParam(required = false) String to,
            @Parameter(description = "报表科目级别 1/2/3，缺省 3", example = "3")
            @RequestParam(required = false) Integer level,
            @Parameter(description = "科目编码前缀过滤（选一级即看其子树）", example = "1002")
            @RequestParam(required = false) String subjectCode,
            @Parameter(description = "币种过滤", example = "CNY")
            @RequestParam(required = false) String currency,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return subjectBalanceReportService.page(dimension, from, to, level, subjectCode, currency, page, pageSize);
    }

    @Operation(summary = "科目余额表导出",
            description = "与分页查询同一查询服务、同一筛选条件（日 ≤31 天 / 月 ≤12 个连续月）的流式 xlsx 导出，"
                    + "列与页面一致（科目列输出「编码 名称」、方向列输出借/贷/平、金额两位小数、日期/月份为文本）；"
                    + "先校验行数上限，超过 fmp.export.max-rows 返回 422 统一错误体（REPORT_EXPORT_TOO_LARGE）；"
                    + "Content-Disposition 文件名含报表名与期间。")
    @GetMapping("/subject-balances/export")
    public ResponseEntity<StreamingResponseBody> exportSubjectBalances(
            @Parameter(description = "维度：DAY 日 / MONTH 月，缺省 MONTH", example = "MONTH")
            @RequestParam(required = false) String dimension,
            @Parameter(description = "期间起点：日 yyyy-MM-dd、月 yyyy-MM（必填）", required = true, example = "2026-01")
            @RequestParam(required = false) String from,
            @Parameter(description = "期间终点：日 yyyy-MM-dd、月 yyyy-MM（必填）", required = true, example = "2026-01")
            @RequestParam(required = false) String to,
            @Parameter(description = "报表科目级别 1/2/3，缺省 3", example = "3")
            @RequestParam(required = false) Integer level,
            @Parameter(description = "科目编码前缀过滤（选一级即看其子树）", example = "1002")
            @RequestParam(required = false) String subjectCode,
            @Parameter(description = "币种过滤", example = "CNY")
            @RequestParam(required = false) String currency) {
        SubjectBalanceExport export = subjectBalanceReportService.exportRows(
                dimension, from, to, level, subjectCode, currency);
        exportSupport.checkLimit(export.rows().size(), "REPORT_EXPORT_TOO_LARGE");
        return exportSupport.streamingXlsx(
                "科目余额表_" + export.periodFrom() + "_" + export.periodTo() + ".xlsx",
                out -> subjectBalanceReportService.writeExport(out, export.rows()));
    }
}
