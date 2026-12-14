package com.fmp.accounting.job.service;

import com.fmp.accounting.job.api.BatchJobDetailResponse;
import com.fmp.accounting.job.api.BatchJobListResponse;
import com.fmp.accounting.job.api.BatchItemResponse;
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

    /** 批次列表（服务端分页 + 本页批次 item 四态统计）。期间必填：dateFrom/dateTo 缺失 400（created_at）。 */
    @Transactional(readOnly = true)
    public PageResponse<BatchJobListResponse> page(String jobType, BatchStatus status,
                                                   LocalDate dateFrom, LocalDate dateTo,
                                                   String sortField, String sortOrder,
                                                   int page, int pageSize) {
        LocalDate[] range = JobQuerySupport.requireRange(dateFrom, dateTo);
        PageRequest pageRequest = JobQuerySupport.clampPage(page, pageSize);
        String statusName = status == null ? null : status.name();
        long total = batchMapper.countPage(jobType, statusName, range[0], range[1]);
        List<BatchJob> list = batchMapper.selectPage(jobType, statusName, range[0], range[1],
                sortField, sortOrder,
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

    /**
     * 批次逐条明细分页（工单 09b，P4 规格「逐条失败原因在批次查询中可见」）：
     * 批次不存在 404；可选 status 过滤（非法 400 由 {@link JobQuerySupport#parseItemStatus} 承载）。
     */
    @Transactional(readOnly = true)
    public PageResponse<BatchItemResponse> pageItems(long batchId, String status,
                                                     int page, int pageSize) {
        if (batchMapper.selectById(batchId) == null) {
            throw BizException.notFound("JOB_BATCH_NOT_FOUND", "批次不存在：" + batchId);
        }
        return batchItemService.pageByBatch(batchId, JobQuerySupport.parseItemStatus(status), page, pageSize)
                .map(BatchItemResponse::from);
    }

}
