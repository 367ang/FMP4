package com.fmp.accounting.job.service;

import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.domain.JobRun;
import com.fmp.accounting.job.infra.JobRunMapper;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.api.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * 运行日志查询用例（工单 09 任务中心）：job_run 列表（batchId/status/创建日期范围筛选 + 分页）。
 *
 * <p>服务端强制口径：期间必填（缺失 400）按 {@code created_at} 过滤，日期跨度最多 31 天（§4.2）。
 */
@Service
public class JobRunQueryService {

    private final JobRunMapper runMapper;

    public JobRunQueryService(JobRunMapper runMapper) {
        this.runMapper = runMapper;
    }

    /** 运行日志列表（服务端分页）。期间必填：dateFrom/dateTo 缺失 400。 */
    @Transactional(readOnly = true)
    public PageResponse<JobRun> page(Long batchId, BatchStatus status,
                                     LocalDate dateFrom, LocalDate dateTo,
                                     String sortField, String sortOrder, int page, int pageSize) {
        LocalDate[] range = JobQuerySupport.requireRange(dateFrom, dateTo);
        PageRequest pageRequest = JobQuerySupport.clampPage(page, pageSize);
        String statusName = status == null ? null : status.name();
        long total = runMapper.countPage(batchId, statusName, range[0], range[1]);
        var list = runMapper.selectPage(batchId, statusName, range[0], range[1],
                sortField, sortOrder,
                pageRequest.getPageSize(), pageRequest.offset());
        return PageResponse.of(total, pageRequest, list);
    }

}
