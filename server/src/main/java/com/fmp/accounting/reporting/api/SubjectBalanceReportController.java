package com.fmp.accounting.reporting.api;

import com.fmp.accounting.reporting.service.SubjectBalanceReportService;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 报表查询端点（工单 03 tracer）：科目余额表（服务端分页、只读）。
 *
 * <p>展示口径（概要设计 §9.1）：期初/期末余额以「方向 + 绝对金额」展示；
 * 错误返回统一错误体（code/message/details/traceId），越界或颠倒范围返回 400。
 */
@Tag(name = "reports", description = "查询报表 · 科目余额表")
@RestController
@RequestMapping("/api/v1/reports")
public class SubjectBalanceReportController {

    private final SubjectBalanceReportService subjectBalanceReportService;

    public SubjectBalanceReportController(SubjectBalanceReportService subjectBalanceReportService) {
        this.subjectBalanceReportService = subjectBalanceReportService;
    }

    @Operation(summary = "科目余额表",
            description = "行 = 科目 × 期间 × 币种；一/二级行 = 末级后代科目之和；期初 = 期间开始前净额累计、"
                    + "期末 = 期初 + 本期净额（净额>0 借、<0 贷、=0 平，余额以方向 + 绝对金额展示）；"
                    + "日/月同一科目日发生来源；按币种分行、一期不折算。"
                    + "日维度范围 ≤31 天、月维度 ≤12 个连续月，缺省默认当月/当月整月；越界或颠倒返回 400。")
    @GetMapping("/subject-balances")
    public PageResponse<SubjectBalanceRow> subjectBalances(
            @Parameter(description = "维度：DAY 日 / MONTH 月，缺省 MONTH", example = "MONTH")
            @RequestParam(required = false) String dimension,
            @Parameter(description = "期间起点：日 yyyy-MM-dd、月 yyyy-MM，缺省当月/当月整月", example = "2026-01")
            @RequestParam(required = false) String from,
            @Parameter(description = "期间终点：日 yyyy-MM-dd、月 yyyy-MM，缺省当月/当月整月", example = "2026-01")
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
}
