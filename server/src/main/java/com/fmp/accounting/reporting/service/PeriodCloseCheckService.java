package com.fmp.accounting.reporting.service;

import com.fmp.accounting.reporting.api.PeriodCloseCheckCreateRequest;
import com.fmp.accounting.reporting.api.PeriodCloseCheckCreatedResponse;
import com.fmp.accounting.reporting.api.PeriodCloseCheckDetailResponse;
import com.fmp.accounting.reporting.api.PeriodCloseCheckItemResponse;
import com.fmp.accounting.reporting.api.PeriodCloseCheckRow;
import com.fmp.accounting.reporting.api.PeriodCloseCheckSnapshotResponse;
import com.fmp.accounting.reporting.api.PeriodCloseCheckSummaryResponse;
import com.fmp.accounting.reporting.domain.CloseCheckType;
import com.fmp.accounting.reporting.infra.CloseCheckItemRow;
import com.fmp.accounting.reporting.infra.CloseCheckMapper;
import com.fmp.accounting.reporting.infra.CloseCheckRunRow;
import com.fmp.accounting.reporting.infra.CloseCheckSummaryRow;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.batch.BatchLauncher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.YearMonth;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 关账检查服务（工单 14，ADR-0007）：创建（异步批次）、历史运行列表、运行详情与逐项结果。
 *
 * <p>创建单事务：period 校验（非法 400 {@code REPORT_PERIOD_INVALID}）→ requestId 幂等
 * （重复提交<b>原样返回已有运行</b> 202，与执行批创建同款；不传 requestId 允许对同一期间
 * 多次检查，每次产生新运行与新快照）→ {@link BatchLauncher#launch} 创建 batch_job（PENDING）
 * → 同事务写 {@code close_check_run}（batch_id 1:1）。执行由 job worker 认领并经
 * {@link PeriodCloseCheckHandler} 回调六类检查；批次状态/统计经 job 的
 * {@code /api/v1/batch-jobs/{id}}（reporting 不读 batch_job）。
 *
 * <p>列表口径：periodFrom/periodTo 期间必填（两端缺失 400 {@code REPORT_QUERY_PERIOD_REQUIRED}，
 * B 端第五轮 Q14 收紧）；范围跨度最多 1 个自然月（31 天口径的自然月映射）；颠倒 400。
 */
@Service
public class PeriodCloseCheckService {

    /** 批处理任务类型（BatchHandler SPI 注册键） */
    public static final String JOB_TYPE = "CLOSE_CHECK";

    /** period 格式：yyyy-MM 合法自然月（与 handler 校验同口径）。 */
    private static final Pattern PERIOD_PATTERN = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");

    /** 单页最大条数上限（照 reporting 既有口径）。 */
    private static final int MAX_PAGE_SIZE = 200;

    private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

    private final BatchLauncher batchLauncher;
    private final CloseCheckMapper closeCheckMapper;

    public PeriodCloseCheckService(BatchLauncher batchLauncher, CloseCheckMapper closeCheckMapper) {
        this.batchLauncher = batchLauncher;
        this.closeCheckMapper = closeCheckMapper;
    }

    /**
     * 创建检查运行（202 语义）：requestId 幂等——重复提交原样返回已有运行（202 + 原运行
     * id/batchId，不新建、不产生重复快照）；同一期间允许多次检查（每次新运行）。
     */
    @Transactional
    public PeriodCloseCheckCreatedResponse create(PeriodCloseCheckCreateRequest request) {
        requirePeriod(request.period());

        if (request.requestId() != null && !request.requestId().isBlank()) {
            var existing = closeCheckMapper.selectRunByRequestId(request.requestId());
            if (existing.isPresent()) {
                return toCreatedResponse(existing.get());
            }
        }

        long batchId = batchLauncher.launch(JOB_TYPE, buildParams(request.period()), null);
        var run = new CloseCheckRunRow();
        run.setPeriod(request.period());
        run.setRequestId(request.requestId());
        run.setBatchId(batchId);
        run.setStatus("PENDING");
        run.setCreatedBy(request.createdBy());
        closeCheckMapper.insertRun(run);
        return new PeriodCloseCheckCreatedResponse(run.getId(), batchId, run.getStatus());
    }

    /** 历史运行列表：期间必填 + 跨度 ≤1 个自然月 + 状态筛选 + 服务端分页 + 排序（ADR-0010）。 */
    @Transactional(readOnly = true)
    public PageResponse<PeriodCloseCheckRow> page(String periodFrom, String periodTo,
                                                  String status, String sortField, String sortOrder,
                                                  int page, int pageSize) {
        String[] range = resolvePeriodRange(periodFrom, periodTo);
        if (page < 1 || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw BizException.badRequest("REPORT_PAGE_INVALID",
                    "page 最小为 1，pageSize 取值 1～" + MAX_PAGE_SIZE);
        }
        PageRequest pageRequest = new PageRequest();
        pageRequest.setPage(page);
        pageRequest.setPageSize(pageSize);
        long total = closeCheckMapper.countRuns(range[0], range[1], status);
        List<PeriodCloseCheckRow> rows = closeCheckMapper
                .selectRuns(range[0], range[1], status, sortField, sortOrder,
                        pageRequest.offset(), pageRequest.getPageSize())
                .stream().map(PeriodCloseCheckService::toRow).toList();
        return PageResponse.of(total, pageRequest, rows);
    }

    /** 运行详情（404 统一错误体）：run 全量 + 快照摘要（不可变）+ 六类计数。批次状态经 job 详情端点组合。 */
    @Transactional(readOnly = true)
    public PeriodCloseCheckDetailResponse getById(long id) {
        CloseCheckRunRow run = requireRun(id);
        return new PeriodCloseCheckDetailResponse(run.getId(), run.getPeriod(), run.getRequestId(),
                run.getBatchId(), run.getStatus(), run.getStartedAt(), run.getFinishedAt(),
                run.getCreatedBy(), run.getCreatedAt(),
                resolveSnapshot(run.getId()), toSummaryResponses(closeCheckMapper.selectSummariesByRunId(run.getId())));
    }

    /** 六类逐项结果（404 统一错误体）：逐项状态/计数/命中摘要，按检查类型声明序输出。 */
    @Transactional(readOnly = true)
    public List<PeriodCloseCheckItemResponse> getItems(long id) {
        CloseCheckRunRow run = requireRun(id);
        Map<String, CloseCheckItemRow> items = closeCheckMapper.selectItemsByRunId(run.getId()).stream()
                .collect(Collectors.toMap(CloseCheckItemRow::getCheckType, Function.identity()));
        Map<String, CloseCheckSummaryRow> summaries = closeCheckMapper.selectSummariesByRunId(run.getId()).stream()
                .collect(Collectors.toMap(CloseCheckSummaryRow::getCheckType, Function.identity()));
        return Arrays.stream(CloseCheckType.values())
                .filter(type -> items.containsKey(type.name()))
                .map(type -> {
                    CloseCheckItemRow item = items.get(type.name());
                    CloseCheckSummaryRow summary = summaries.get(type.name());
                    return new PeriodCloseCheckItemResponse(item.getCheckType(), item.getItemKey(),
                            item.getStatus(), item.getResultMessage(),
                            summary == null ? 0 : summary.getTotal(),
                            summary == null ? 0 : summary.getPassed(),
                            summary == null ? 0 : summary.getException(),
                            summary == null ? 0 : summary.getAdvisory());
                })
                .toList();
    }

    // ------------------------------------------------------------- 私有

    private static PeriodCloseCheckRow toRow(CloseCheckRunRow run) {
        return new PeriodCloseCheckRow(run.getId(), run.getPeriod(), run.getRequestId(), run.getBatchId(),
                run.getStatus(), run.getStartedAt(), run.getFinishedAt(), run.getCreatedBy(), run.getCreatedAt());
    }

    private static PeriodCloseCheckCreatedResponse toCreatedResponse(CloseCheckRunRow run) {
        return new PeriodCloseCheckCreatedResponse(run.getId(), run.getBatchId(), run.getStatus());
    }

    private static List<PeriodCloseCheckSummaryResponse> toSummaryResponses(List<CloseCheckSummaryRow> rows) {
        // 按六类声明序输出（缺行补 0 占位，检查完成前可见六行结构）
        Map<String, CloseCheckSummaryRow> byType = rows.stream()
                .collect(Collectors.toMap(CloseCheckSummaryRow::getCheckType, Function.identity()));
        return Arrays.stream(CloseCheckType.values())
                .map(type -> {
                    CloseCheckSummaryRow row = byType.get(type.name());
                    return new PeriodCloseCheckSummaryResponse(type.name(),
                            row == null ? 0 : row.getTotal(),
                            row == null ? 0 : row.getPassed(),
                            row == null ? 0 : row.getException(),
                            row == null ? 0 : row.getAdvisory());
                })
                .toList();
    }

    /** 解析快照内容为摘要响应（prepare 前无快照 → null；解析失败同样返回 null，不阻断详情）。 */
    private PeriodCloseCheckSnapshotResponse resolveSnapshot(long runId) {
        String content = closeCheckMapper.selectSnapshotContent(runId).orElse(null);
        if (content == null || content.isBlank()) {
            return null;
        }
        try {
            JsonNode node = JSON_MAPPER.readTree(content);
            return new PeriodCloseCheckSnapshotResponse(
                    node.path("period").asText(null),
                    node.path("periodStart").asText(null),
                    node.path("periodEnd").asText(null),
                    node.path("voucherCount").asLong(0),
                    node.path("manualVoucherCount").asLong(0),
                    node.path("targetRecordCount").asLong(0),
                    node.path("interfaceLineCount").asLong(0));
        } catch (Exception e) {
            return null;
        }
    }

    private static void requirePeriod(String period) {
        if (period == null || !PERIOD_PATTERN.matcher(period).matches()) {
            throw BizException.badRequest("REPORT_PERIOD_INVALID",
                    "period 须为 yyyy-MM 格式的合法自然月：" + period);
        }
    }

    /**
     * 期间范围解析：期间必填（任一端缺失 400 {@code REPORT_QUERY_PERIOD_REQUIRED}，
     * B 端第五轮 Q14 收紧，与 JobQuerySupport 两端必填口径一致，删除「缺省填当月」分支）；
     * 颠倒 → 400；跨度 > 1 个自然月 → 400
     * （31 天口径的自然月映射——一个自然月最多 31 天）。
     */
    private static String[] resolvePeriodRange(String periodFrom, String periodTo) {
        if (periodFrom == null || periodFrom.isBlank() || periodTo == null || periodTo.isBlank()) {
            throw BizException.badRequest("REPORT_QUERY_PERIOD_REQUIRED",
                    "查询期间必填：periodFrom 与 periodTo 均须提供（yyyy-MM）");
        }
        String from = periodFrom;
        String to = periodTo;
        requirePeriod(from);
        requirePeriod(to);
        if (from.compareTo(to) > 0) {
            throw BizException.badRequest("REPORT_RANGE_REVERSED",
                    "期间范围颠倒：periodFrom(" + from + ") 晚于 periodTo(" + to + ")");
        }
        YearMonth fromMonth = YearMonth.parse(from);
        YearMonth toMonth = YearMonth.parse(to);
        if (toMonth.isAfter(fromMonth.plusMonths(1))) {
            throw BizException.badRequest("REPORT_RANGE_TOO_WIDE",
                    "查询期间跨度最多 1 个自然月（≤31 天口径）：" + from + " ~ " + to);
        }
        return new String[]{from, to};
    }

    private CloseCheckRunRow requireRun(long id) {
        return closeCheckMapper.selectRunById(id)
                .orElseThrow(() -> BizException.notFound("REPORT_CLOSE_CHECK_NOT_FOUND",
                        "关账检查运行不存在：" + id));
    }

    private static String buildParams(String period) {
        Map<String, String> params = new HashMap<>();
        params.put("period", period);
        try {
            return JSON_MAPPER.writeValueAsString(params);
        } catch (Exception e) {
            throw new IllegalStateException("批次参数序列化失败", e);
        }
    }
}
