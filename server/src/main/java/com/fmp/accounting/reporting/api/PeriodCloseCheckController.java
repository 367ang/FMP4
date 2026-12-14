package com.fmp.accounting.reporting.api;

import com.fmp.accounting.reporting.service.PeriodCloseCheckService;
import com.fmp.accounting.shared.api.ListSortSupport;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 关账检查端点（工单 14，ADR-0007 / 概要设计 §9.3）：对指定自然月异步执行六类账务完整性检查，
 * 完成后输出检查结果语义（CHECK_PASSED / HAS_EXCEPTIONS）与六类计数、命中摘要与不可变检查快照。
 *
 * <p>批次状态不在本组端点返回——批次状态/统计经既有 {@code GET /api/v1/batch-jobs/{id}}
 * 获取（batch_job 唯一来源，reporting 不读 batch_job，前端组合两者并轮询）。
 * 错误返回统一错误体（code/message/details/traceId）：period 非法 400 REPORT_PERIOD_INVALID、
 * 期间范围超宽 400 REPORT_RANGE_TOO_WIDE、颠倒 400 REPORT_RANGE_REVERSED、运行不存在 404。
 */
@Tag(name = "period-close-checks", description = "查询报表 · 关账检查")
@RestController
@RequestMapping("/api/v1/period-close-checks")
@Validated
public class PeriodCloseCheckController {

    /** 关账检查历史运行列表可排序字段白名单（{@code GET /api/v1/period-close-checks}） */
    static final List<String> CLOSE_CHECK_RUN_SORT_FIELDS = List.of("period", "status", "createdAt");

    private final PeriodCloseCheckService periodCloseCheckService;

    public PeriodCloseCheckController(PeriodCloseCheckService periodCloseCheckService) {
        this.periodCloseCheckService = periodCloseCheckService;
    }

    @Operation(summary = "发起关账检查",
            description = "对指定自然月发起六类检查（异步批次，202 + {id, batchId}）："
                    + "经 shared BatchLauncher 创建批次、同事务写检查运行行（batch_id 1:1），"
                    + "执行由 job worker 认领，六类检查逐类一个批次项（每类一个事务，失败隔离、重跑只补未完成类）。"
                    + "requestId 幂等：重复提交原样返回已有运行（202，不新建、不产生重复快照）；"
                    + "同一期间允许多次检查（不传 requestId 或传新 requestId，每次产生新运行与新快照）。"
                    + "period 非法返回 400（REPORT_PERIOD_INVALID）。"
                    + "批次状态经 GET /api/v1/batch-jobs/{batchId} 轮询；"
                    + "完成后 GET /{id} 看检查结果（CHECK_PASSED / HAS_EXCEPTIONS）。")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PeriodCloseCheckCreatedResponse create(@Valid @RequestBody PeriodCloseCheckCreateRequest request) {
        return periodCloseCheckService.create(request);
    }

    @Operation(summary = "关账检查历史运行列表",
            description = "期间范围（periodFrom/periodTo，yyyy-MM，期间必填：两端缺失 400 "
                    + "REPORT_QUERY_PERIOD_REQUIRED）+ 状态筛选 + 服务端分页："
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认发起时间倒序；"
                    + "跨度最多 1 个自然月（≤31 天口径的自然月映射），超宽 400（REPORT_RANGE_TOO_WIDE）、"
                    + "颠倒 400（REPORT_RANGE_REVERSED）；按发起时间倒序。")
    @GetMapping
    public PageResponse<PeriodCloseCheckRow> list(
            @Parameter(description = "检查期间起 yyyy-MM（必填）", required = true, example = "2099-01")
            @RequestParam(required = false) String periodFrom,
            @Parameter(description = "检查期间止 yyyy-MM（必填）", required = true, example = "2099-01")
            @RequestParam(required = false) String periodTo,
            @Parameter(description = "运行状态过滤（可选）：PENDING/RUNNING/CHECK_PASSED/HAS_EXCEPTIONS/FAILED")
            @RequestParam(required = false) String status,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：period/status/createdAt；"
                    + "只传 sortField 默认升序，全空 = 默认发起时间倒序",
                    schema = @Schema(allowableValues = {"period", "status", "createdAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, CLOSE_CHECK_RUN_SORT_FIELDS,
                "REPORT_SORT_FIELD_INVALID", "REPORT_SORT_ORDER_INVALID");
        return periodCloseCheckService.page(periodFrom, periodTo, status,
                sort.sortField(), sort.sortOrder(), page, pageSize);
    }

    @Operation(summary = "关账检查运行详情",
            description = "运行全量 + 不可变检查快照摘要（期间边界与检查输入计数，写入后不可变）"
                    + "+ 六类计数（total/passed/exception/advisory——提示项命中计入 advisory、"
                    + "不计入异常、不阻断通过）。批次状态/统计经 GET /api/v1/batch-jobs/{batchId} "
                    + "组合（前端组合，batch_job 唯一来源）。运行不存在 404（统一错误体）。")
    @GetMapping("/{id}")
    public PeriodCloseCheckDetailResponse detail(@PathVariable("id") long id) {
        return periodCloseCheckService.getById(id);
    }

    @Operation(summary = "关账检查逐项结果",
            description = "六类检查逐项（按检查类型声明序）：check_type/status（PENDING/RUNNING/PASSED/EXCEPTION）"
                    + "/计数/result_message 命中摘要。阻断异常命中 EXCEPTION（红色渲染），"
                    + "提示项命中仍 PASSED（中性灰渲染，advisory 计数 > 0）。运行不存在 404。")
    @GetMapping("/{id}/items")
    public List<PeriodCloseCheckItemResponse> items(@PathVariable("id") long id) {
        return periodCloseCheckService.getItems(id);
    }
}
