package com.fmp.accounting.job.service;

import com.fmp.accounting.job.api.BatchJobDetailResponse;
import com.fmp.accounting.job.api.BatchJobListResponse;
import com.fmp.accounting.job.domain.BatchItemStatus;
import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.infra.BatchJobMapper;
import com.fmp.accounting.job.infra.JobRunMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

/**
 * 批次查询用例（工单 09 任务中心）：列表（jobType/status/创建日期范围筛选 + item 四态统计）
 * 与详情（统计、最近一次运行、错误信息、params 与时间）。
 *
 * <p>统计口径：batch_item 按 {@code batch_id, status} 分组的 SQL 聚合，一次查出本页所需批次，
 * 不读全量明细（工单 09 验收项）；批次终态以 batch_job 为唯一来源。
 */
@Service
public class BatchJobQueryService {

    private static final int MAX_SPAN_DAYS = 31;
    private static final int MAX_PAGE_SIZE = 200;

    private final BatchJobMapper batchMapper;
    private final BatchItemService batchItemService;
    private final JobRunMapper runMapper;

    public BatchJobQueryService(BatchJobMapper batchMapper,
                                BatchItemService batchItemService,
                                JobRunMapper runMapper) {
        this.batchMapper = batchMapper;
        this.batchItemService = batchItemService;
        this.runMapper = runMapper;
    }

    /** 批次列表（服务端分页 + 本页批次 item 四态统计）。dateFrom/dateTo 缺省默认当月（created_at）。 */
    @Transactional(readOnly = true)
    public PageResponse<BatchJobListResponse> page(String jobType, BatchStatus status,
                                                   LocalDate dateFrom, LocalDate dateTo,
                                                   int page, int pageSize) {
        LocalDate[] range = requireRange(dateFrom, dateTo);
        PageRequest pageRequest = new PageRequest();
        pageRequest.setPage(Math.max(page, 1));
        pageRequest.setPageSize(Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE));
        String statusName = status == null ? null : status.name();
        long total = batchMapper.countPage(jobType, statusName, range[0], range[1]);
        List<BatchJob> list = batchMapper.selectPage(jobType, statusName, range[0], range[1],
                pageRequest.getPageSize(), pageRequest.offset());
        // 本页批次的 item 统计一次聚合查出（GROUP BY batch_id, status），不逐批读明细
        Map<Long, Map<BatchItemStatus, Integer>> counts =
                batchItemService.countByBatchIds(list.stream().map(BatchJob::getId).toList());
        List<BatchJobListResponse> rows = list.stream()
                .map(job -> BatchJobListResponse.from(job,
                        BatchRuntime.ItemStatistics.from(counts.getOrDefault(job.getId(), Map.of()))))
                .toList();
        return PageResponse.of(total, pageRequest, rows);
    }

    /** 批次详情（统计 + 最近一次运行 + 错误信息 + params 与时间）。不存在 404。 */
    @Transactional(readOnly = true)
    public BatchJobDetailResponse getDetail(long id) {
        BatchJob job = batchMapper.selectById(id);
        if (job == null) {
            throw BizException.notFound("JOB_BATCH_NOT_FOUND", "批次不存在：" + id);
        }
        Map<BatchItemStatus, Integer> counts = batchItemService.countByBatch(id);
        List<com.fmp.accounting.job.domain.JobRun> runs = runMapper.selectByBatchId(id);
        return BatchJobDetailResponse.from(job,
                BatchRuntime.ItemStatistics.from(counts),
                runs.isEmpty() ? null : runs.get(runs.size() - 1));
    }

    /** 日期范围校验（跨度 ≤31 天）+ 默认当月。 */
    private LocalDate[] requireRange(LocalDate dateFrom, LocalDate dateTo) {
        LocalDate[] range = new LocalDate[2];
        if (dateFrom == null && dateTo == null) {
            YearMonth month = YearMonth.now();
            range[0] = month.atDay(1);
            range[1] = month.atEndOfMonth();
            return range;
        }
        if (dateFrom != null && dateTo != null
                && dateTo.toEpochDay() - dateFrom.toEpochDay() >= MAX_SPAN_DAYS) {
            throw BizException.badRequest("JOB_QUERY_SPAN_TOO_LARGE",
                    "查询日期跨度最多 31 天（§4.2）：" + dateFrom + " ~ " + dateTo);
        }
        range[0] = dateFrom;
        range[1] = dateTo;
        return range;
    }
}
