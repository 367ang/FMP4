package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.fmp.accounting.reporting.service.ReconciliationReportService;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.XlsxExportSupport;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.LocalDate;
import java.util.List;

/**
 * 业财对账查询与导出端点（工单 12 + 13，概要设计 §9.2 / ADR-0008）：锚点行 = 事件来源范围内
 * 目标记录，跳 A（接口行 → 目标列，按该记录最近一次 target_record_history 的数据规则快照）+
 * 跳 B（目标列 → 分录金额，按凭证冻结快照）+ 同期红冲对提示项 + 结构差异 + 状态展示 +
 * 手工凭证「财务自录」来源域；双向穿透锚点（sourceLineId/interfaceCode/voucherId）随行输出。
 *
 * <p>错误返回统一错误体（code/message/details/traceId）：事件缺省 400、日期跨度 >31 天 400、
 * diffType 非法 400、事件无冻结快照 404、对账行数超限 422（REPORT_RESULT_TOO_LARGE，
 * 导出与列表共用同一行数预检）。
 */
@Tag(name = "reports", description = "查询报表 · 业财对账")
@RestController
@RequestMapping("/api/v1/reports/reconciliation")
public class ReconciliationReportController {

    private final ReconciliationReportService reconciliationReportService;
    private final XlsxExportSupport exportSupport;

    public ReconciliationReportController(ReconciliationReportService reconciliationReportService,
                                          XlsxExportSupport exportSupport) {
        this.reconciliationReportService = reconciliationReportService;
        this.exportSupport = exportSupport;
    }

    @Operation(summary = "业财对账",
            description = "以目标记录为锚点（ADR-0008）：对账列由配置推出——凭证表模板 SUM 数值字段"
                    + "（display_order 最小者）→ 冻结快照规则行 → sourceField（= 目标表列）；"
                    + "跳 A 期望 = line_values[sourceFieldCode] × symbol（或常量）对目标列"
                    + "（规则取该记录最近一次 target_record_history 的 rule_release_id 快照，"
                    + "无历史行标 NO_SOURCE_HISTORY 提示项）；"
                    + "跳 B 期望 = |目标列 × symbol| 对 entry_line.amount（规则取凭证 rule_release_id 快照，"
                    + "不回查当前配置）。差异类型：IFACE_TARGET_MISMATCH（跳 A 不一致）、"
                    + "TARGET_VOUCHER_MISMATCH（跳 B 不一致）、"
                    + "AMOUNT_RULE_UNSUPPORTED（提示项——MAPPING/多段拼接无法沿配置比对）、"
                    + "SAME_PERIOD_REVERSAL_PAIR（提示项——同期红冲对）、NO_SOURCE_HISTORY（提示项——无处理历史）、"
                    + "MISSING_VOUCHER/DUPLICATE_VOUCHER/REVERSAL_LINK_MISSING/CURRENCY_MISMATCH/UNBALANCED"
                    + "（结构差异）；NEW/GENERATED_ERROR/已回滚以状态列呈现（不以差异 0 伪装闭环）。"
                    + "业务值/锚点值/账务值/差额四列展示（差额 = 业务值 − 账务值，展示指标），"
                    + "行带业务币种/目标币种与穿透锚点（sourceLineId/interfaceCode/voucherId）。"
                    + "手工凭证行归「财务自录」来源域（录入人/复核状态，不做两跳比对）。"
                    + "期间必填（dateFrom/dateTo 缺失 400 REPORT_QUERY_PERIOD_REQUIRED）、日期跨度 ≤31 天；"
                    + "bizNo/batchId 精确、status/diffType/currency 可选；"
                    + "batchId 与 status 仅作用于锚点行（手工凭证行不适用/状态域不同，不过筛）；服务端分页；"
                    + "对账行数超 fmp.export.max-rows 返回 422（REPORT_RESULT_TOO_LARGE）。")
    @GetMapping
    public PageResponse<ReconciliationRow> reconciliation(
            @Parameter(description = "会计事件 ID（必填——对账按会计事件维度；缺失返回 400）", required = true, example = "101")
            @RequestParam(required = false) Long eventId,
            @Parameter(description = "会计日期起点 yyyy-MM-dd（必填）", required = true, example = "2099-01-01")
            @RequestParam(required = false) String dateFrom,
            @Parameter(description = "会计日期终点 yyyy-MM-dd（必填）", required = true, example = "2099-01-31")
            @RequestParam(required = false) String dateTo,
            @Parameter(description = "业务单号（可选，精确匹配锚点行；手工凭证行不受影响）", example = "PAY20261101001")
            @RequestParam(required = false) String bizNo,
            @Parameter(description = "生成批次 ID（可选，精确匹配锚点行 target_record.batch_id；手工凭证行不适用、不过筛）", example = "1001")
            @RequestParam(required = false) Long batchId,
            @Parameter(description = "账务状态过滤（可选，仅锚点行；手工凭证行状态域不同、不过筛）："
                    + "NEW/GENERATED/GENERATED_ERROR/REV_GENERATED")
            @RequestParam(required = false) String status,
            @Parameter(description = "差异类型过滤（可选）：IFACE_TARGET_MISMATCH/TARGET_VOUCHER_MISMATCH/"
                    + "AMOUNT_RULE_UNSUPPORTED/SAME_PERIOD_REVERSAL_PAIR/NO_SOURCE_HISTORY/"
                    + "MISSING_VOUCHER/DUPLICATE_VOUCHER/REVERSAL_LINK_MISSING/CURRENCY_MISMATCH/UNBALANCED")
            @RequestParam(required = false) String diffType,
            @Parameter(description = "币种过滤（可选）", example = "CNY")
            @RequestParam(required = false) String currency,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return reconciliationReportService.page(eventId, dateFrom, dateTo, bizNo, batchId, status,
                diffType, currency, page, pageSize);
    }

    @Operation(summary = "业财对账导出",
            description = "与分页查询同一查询服务、同一筛选条件（去掉分页）的流式 xlsx 导出："
                    + "行集在内存合并后先校验行数上限（超过 fmp.export.max-rows 返回 422 统一错误体 "
                    + "REPORT_RESULT_TOO_LARGE，与列表分页同一预检），列与页面一致（业务值/锚点值/账务值/差额四列，"
                    + "方向/状态/差异类型输出中文文案、提示项标注「（提示项）」后缀），"
                    + "Content-Disposition 文件名「业财对账_<from>_<to>.xlsx」。")
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> exportReconciliation(
            @Parameter(description = "会计事件 ID（必填）", required = true, example = "101")
            @RequestParam(required = false) Long eventId,
            @Parameter(description = "会计日期起点 yyyy-MM-dd（必填）", required = true, example = "2099-01-01")
            @RequestParam(required = false) String dateFrom,
            @Parameter(description = "会计日期终点 yyyy-MM-dd（必填）", required = true, example = "2099-01-31")
            @RequestParam(required = false) String dateTo,
            @Parameter(description = "业务单号（可选，精确）", example = "PAY20261101001")
            @RequestParam(required = false) String bizNo,
            @Parameter(description = "生成批次 ID（可选，精确）", example = "1001")
            @RequestParam(required = false) Long batchId,
            @Parameter(description = "账务状态过滤（可选）：NEW/GENERATED/GENERATED_ERROR/REV_GENERATED")
            @RequestParam(required = false) String status,
            @Parameter(description = "差异类型过滤（可选）")
            @RequestParam(required = false) String diffType,
            @Parameter(description = "币种过滤（可选）", example = "CNY")
            @RequestParam(required = false) String currency) {
        List<ReconciliationRow> rows = reconciliationReportService.exportRows(
                eventId, dateFrom, dateTo, bizNo, batchId, status, diffType, currency);
        // 双保险：服务层合并预检已按同一口径抛 REPORT_RESULT_TOO_LARGE；此处兜底 XlsxStreamer 的
        // maxRows 行数守卫口径一致（同一错误码，避免同一语义两种 422 码）
        exportSupport.checkLimit(rows.size(), "REPORT_RESULT_TOO_LARGE");
        LocalDate[] range = reconciliationReportService.resolveExportRange(dateFrom, dateTo);
        return exportSupport.streamingXlsx(
                "业财对账_" + range[0] + "_" + range[1] + ".xlsx",
                out -> reconciliationReportService.writeExport(out, rows));
    }
}
