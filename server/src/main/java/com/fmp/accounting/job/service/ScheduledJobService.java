package com.fmp.accounting.job.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.job.api.ScheduledJobCreateRequest;
import com.fmp.accounting.job.api.ScheduledJobResponse;
import com.fmp.accounting.job.api.ScheduledJobUpdateRequest;
import com.fmp.accounting.job.domain.ScheduledJob;
import com.fmp.accounting.job.infra.ScheduledJobMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.api.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.scheduling.support.CronExpression;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * 计划任务用例（工单 09 任务中心）：列表 / 详情 / 创建 / 更新（乐观锁） / 启停（CAS） / 立即执行。
 *
 * <p>服务端强制口径：列表默认当月按 {@code updated_at} 过滤，日期跨度最多 31 天（§4.2）；
 * Cron 非法 400；job_code 重复 409；版本冲突 409；立即执行复用 {@link JobScheduler} 的建批逻辑，
 * 只创建 PENDING 批次（202 由 API 层承载），不推进 cron 调度指针。
 */
@Service
public class ScheduledJobService {

    private static final int MAX_SPAN_DAYS = 31;
    private static final int MAX_PAGE_SIZE = 200;

    private final ScheduledJobMapper scheduledJobMapper;
    private final JobScheduler jobScheduler;
    private final BatchHandlerRegistry handlerRegistry;
    private final ObjectMapper objectMapper;

    public ScheduledJobService(ScheduledJobMapper scheduledJobMapper,
                               JobScheduler jobScheduler,
                               BatchHandlerRegistry handlerRegistry,
                               ObjectMapper objectMapper) {
        this.scheduledJobMapper = scheduledJobMapper;
        this.jobScheduler = jobScheduler;
        this.handlerRegistry = handlerRegistry;
        this.objectMapper = objectMapper;
    }

    /**
     * 计划任务列表（服务端分页）。dateFrom/dateTo 缺省时默认当月（按 updated_at 过滤）。
     */
    @Transactional(readOnly = true)
    public PageResponse<ScheduledJobResponse> page(LocalDate dateFrom, LocalDate dateTo, int page, int pageSize) {
        LocalDate[] range = requireRange(dateFrom, dateTo);
        PageRequest pageRequest = new PageRequest();
        pageRequest.setPage(Math.max(page, 1));
        pageRequest.setPageSize(Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE));
        long total = scheduledJobMapper.countPage(range[0], range[1]);
        var list = scheduledJobMapper.selectPage(range[0], range[1],
                pageRequest.getPageSize(), pageRequest.offset());
        return PageResponse.of(total, pageRequest, list.stream()
                .map(ScheduledJobResponse::from)
                .toList());
    }

    /** 计划任务详情。 */
    @Transactional(readOnly = true)
    public ScheduledJobResponse getById(long id) {
        return ScheduledJobResponse.from(requireExisting(id));
    }

    /** 载入计划任务，不存在 404。 */
    private ScheduledJob requireExisting(long id) {
        ScheduledJob job = scheduledJobMapper.selectById(id);
        if (job == null) {
            throw BizException.notFound("JOB_SCHEDULED_JOB_NOT_FOUND", "计划任务不存在：" + id);
        }
        return job;
    }

    /** 创建计划任务：Cron 校验、jobType 校验、params JSON 校验、job_code 唯一。 */
    @Transactional
    public ScheduledJobResponse create(ScheduledJobCreateRequest request) {
        requireCron(request.cron());
        requireRegisteredJobType(request.jobType());
        requireValidParams(request.params());
        if (scheduledJobMapper.selectByCode(request.jobCode()) != null) {
            throw BizException.conflict("JOB_JOB_CODE_DUPLICATED", "任务编码已存在：" + request.jobCode());
        }
        ScheduledJob job = new ScheduledJob();
        job.setJobCode(request.jobCode());
        job.setJobType(request.jobType());
        job.setCron(request.cron());
        job.setParams(request.params());
        job.setEnabled(request.enabled() == null || request.enabled());
        scheduledJobMapper.insert(job);
        return ScheduledJobResponse.from(scheduledJobMapper.selectById(job.getId()));
    }

    /** 更新计划任务（携带 rowVersion 乐观锁，冲突 409）。 */
    @Transactional
    public ScheduledJobResponse update(long id, ScheduledJobUpdateRequest request) {
        ScheduledJob existing = requireExisting(id);
        requireCron(request.cron());
        requireRegisteredJobType(request.jobType());
        requireValidParams(request.params());
        ScheduledJob sameCode = scheduledJobMapper.selectByCode(request.jobCode());
        if (sameCode != null && sameCode.getId() != id) {
            throw BizException.conflict("JOB_JOB_CODE_DUPLICATED", "任务编码已存在：" + request.jobCode());
        }
        boolean enabled = request.enabled() == null || request.enabled();
        int rows = scheduledJobMapper.updateWithCas(id, request.rowVersion(),
                request.jobCode(), request.jobType(), request.cron(), request.params(), enabled);
        if (rows == 0) {
            throw BizException.conflict("JOB_VERSION_CONFLICT",
                    "计划任务已被他人修改（rowVersion=" + request.rowVersion() + "，当前=" + existing.getRowVersion() + "）");
        }
        return ScheduledJobResponse.from(scheduledJobMapper.selectById(id));
    }

    /** 启停（CAS）；rowVersion 不匹配 409。 */
    @Transactional
    public ScheduledJobResponse setEnabled(long id, boolean enabled, int rowVersion) {
        requireExisting(id);
        int rows = scheduledJobMapper.setEnabledWithCas(id, rowVersion, enabled);
        if (rows == 0) {
            throw BizException.conflict("JOB_VERSION_CONFLICT",
                    "计划任务已被他人修改（rowVersion=" + rowVersion + "）");
        }
        return ScheduledJobResponse.from(scheduledJobMapper.selectById(id));
    }

    /**
     * 立即执行：创建 PENDING 批次并返回 batchId（202 由 API 层承载）。
     * 复用调度器的建批逻辑，不推进 cron 调度指针（下次计划触发时间不变）。
     */
    @Transactional
    public long runNow(long id) {
        return jobScheduler.createBatchFor(requireExisting(id));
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

    /** Cron 表达式校验（Spring 6 字段格式），非法 400。 */
    private void requireCron(String cron) {
        try {
            CronExpression.parse(cron);
        } catch (IllegalArgumentException e) {
            throw BizException.badRequest("JOB_CRON_INVALID", "Cron 表达式非法：" + cron);
        }
    }

    /** jobType 须已注册 BatchHandler，否则批次无人认领（永远 PENDING）。 */
    private void requireRegisteredJobType(String jobType) {
        if (!handlerRegistry.isRegistered(jobType)) {
            throw BizException.badRequest("JOB_TYPE_NOT_REGISTERED",
                    "jobType 未注册 BatchHandler：" + jobType);
        }
    }

    /** params 须为合法 JSON（批次参数透传给 handler，落库 JSONB）。 */
    private void requireValidParams(String params) {
        if (params == null || params.isBlank()) {
            return;
        }
        try {
            objectMapper.readTree(params);
        } catch (Exception e) {
            throw BizException.badRequest("JOB_PARAMS_INVALID", "params 须为合法 JSON 文本");
        }
    }
}
