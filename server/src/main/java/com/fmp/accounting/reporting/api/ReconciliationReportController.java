package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.fmp.accounting.reporting.service.ReconciliationReportService;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 业财对账查询端点（工单 12，概要设计 §9.2 / ADR-0008）：锚点行 = 事件来源范围内目标记录，
 * 跳 B（目标列 → 分录金额，按凭证冻结快照）+ 结构差异 + 状态展示 + 手工凭证「财务自录」来源域。
 * 跳 A（业务值）、双向穿透、导出归工单 13。
 *
 * <p>错误返回统一错误体（code/message/details/traceId）：事件缺省 400、日期跨度 >31 天 400、
 * diffType 非法 400、事件无冻结快照 404、对账行数超限 422（REPORT_RESULT_TOO_LARGE）。
 */
@Tag(name = "reports", description = "查询报表 · 业财对账")
@RestController
@RequestMapping("/api/v1/reports/reconciliation")
public class ReconciliationReportController {

    private final ReconciliationReportService reconciliationReportService;

    public ReconciliationReportController(ReconciliationReportService reconciliationReportService) {
        this.reconciliationReportService = reconciliationReportService;
    }

    @Operation(summary = "业财对账",
            description = "以目标记录为锚点（ADR-0008）：对账列由配置推出——凭证表模板 SUM 数值字段"
                    + "（display_order 最小者）→ 冻结快照规则行 → sourceField（= 目标表列）；"
                    + "跳 B 期望 = |目标列 × symbol| 对 entry_line.amount（规则取凭证 rule_release_id 快照，"
                    + "不回查当前配置）。差异类型：TARGET_VOUCHER_MISMATCH（跳 B 不一致）、"
                    + "AMOUNT_RULE_UNSUPPORTED（提示项——MAPPING/多段拼接无法沿配置比对）、"
                    + "MISSING_VOUCHER/DUPLICATE_VOUCHER/REVERSAL_LINK_MISSING/CURRENCY_MISMATCH/UNBALANCED"
                    + "（结构差异）；NEW/GENERATED_ERROR/已回滚以状态列呈现（不以差异 0 伪装闭环）。"
                    + "手工凭证行归「财务自录」来源域（录入人/复核状态，不做两跳比对）。"
                    + "跳 A 业务值列本工单留 null 占位（工单 13）。"
                    + "日期跨度 ≤31 天、缺省当月；bizNo/batchId 精确、status/diffType/currency 可选；"
                    + "batchId 与 status 仅作用于锚点行（手工凭证行不适用/状态域不同，不过筛）；服务端分页；"
                    + "对账行数超 fmp.export.max-rows 返回 422（REPORT_RESULT_TOO_LARGE）。")
    @GetMapping
    public PageResponse<ReconciliationRow> reconciliation(
            @Parameter(description = "会计事件 ID（必填——对账按会计事件维度；缺失返回 400）", required = true, example = "101")
            @RequestParam(required = false) Long eventId,
            @Parameter(description = "会计日期起点 yyyy-MM-dd（缺省当月首日）", example = "2099-01-01")
            @RequestParam(required = false) String dateFrom,
            @Parameter(description = "会计日期终点 yyyy-MM-dd（缺省当月末）", example = "2099-01-31")
            @RequestParam(required = false) String dateTo,
            @Parameter(description = "业务单号（可选，精确匹配锚点行；手工凭证行不受影响）", example = "PAY20261101001")
            @RequestParam(required = false) String bizNo,
            @Parameter(description = "生成批次 ID（可选，精确匹配锚点行 target_record.batch_id；手工凭证行不适用、不过筛）", example = "1001")
            @RequestParam(required = false) Long batchId,
            @Parameter(description = "账务状态过滤（可选，仅锚点行；手工凭证行状态域不同、不过筛）："
                    + "NEW/GENERATED/GENERATED_ERROR/REV_GENERATED")
            @RequestParam(required = false) String status,
            @Parameter(description = "差异类型过滤（可选）：TARGET_VOUCHER_MISMATCH/AMOUNT_RULE_UNSUPPORTED/"
                    + "MISSING_VOUCHER/DUPLICATE_VOUCHER/REVERSAL_LINK_MISSING/CURRENCY_MISMATCH/UNBALANCED")
            @RequestParam(required = false) String diffType,
            @Parameter(description = "币种过滤（可选）", example = "CNY")
            @RequestParam(required = false) String currency,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return reconciliationReportService.page(eventId, dateFrom, dateTo, bizNo, batchId, status,
                diffType, currency, page, pageSize);
    }
}
