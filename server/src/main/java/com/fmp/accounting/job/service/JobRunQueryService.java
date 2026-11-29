package com.fmp.accounting.job.service;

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
 * <p>服务端强制口径：默认当月按 {@code created_at} 过滤，日期跨度最多 31 天（§4.2）。
 */
@Service
public class JobRunQueryService {

    private static final int MAX_SPAN_DAYS = 31;
    private static final int MAX_PAGE_SIZE = 200;

    private final JobRunMapper runMapper;

    public JobRunQueryService(JobRunMapper runMapper) {
        this.runMapper = runMapper;
    }

    /** 运行日志列表（服务端分页）。dateFrom/dateTo 缺省时默认当月。 */
    @Transactional(readOnly = true)
    public PageResponse<JobRun> page(Long batchId, String status,
                                     LocalDate dateFrom, LocalDate dateTo, int page, int pageSize) {
        LocalDate[] range = requireRange(dateFrom, dateTo);
        PageRequest pageRequest = new PageRequest();
        pageRequest.setPage(Math.max(page, 1));
        pageRequest.setPageSize(Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE));
        long total = runMapper.countPage(batchId, status, range[0], range[1]);
        var list = runMapper.selectPage(batchId, status, range[0], range[1],
                pageRequest.getPageSize(), pageRequest.offset());
        return PageResponse.of(total, pageRequest, list);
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
