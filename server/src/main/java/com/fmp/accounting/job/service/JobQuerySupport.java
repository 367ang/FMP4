package com.fmp.accounting.job.service;

import com.fmp.accounting.job.domain.BatchItemStatus;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;

import java.time.LocalDate;

/**
 * 任务中心查询公共口径（工单 09，job 模块内共用）：期间必填（缺失 400，B 端第五轮 Q14 收紧，
 * 删除「两端均空默认当月」分支）、日期跨度 ≤31 天（§4.2）、分页参数钳制、
 * status 文本转枚举（非法 400 统一错误体）。
 */
public final class JobQuerySupport {

    private static final int MAX_SPAN_DAYS = 31;
    private static final int MAX_PAGE_SIZE = PageRequest.MAX_PAGE_SIZE;

    private JobQuerySupport() {
    }

    /**
     * 期间必填校验（dateFrom/dateTo 均必填，缺失 400 {@code JOB_QUERY_PERIOD_REQUIRED}）
     * + 跨度校验（≤31 天，§4.2，保留）。返回 [dateFrom, dateTo]。
     */
    public static LocalDate[] requireRange(LocalDate dateFrom, LocalDate dateTo) {
        if (dateFrom == null || dateTo == null) {
            throw BizException.badRequest("JOB_QUERY_PERIOD_REQUIRED",
                    "查询期间必填：dateFrom 与 dateTo 均须提供（yyyy-MM-dd）");
        }
        if (dateTo.toEpochDay() - dateFrom.toEpochDay() >= MAX_SPAN_DAYS) {
            throw BizException.badRequest("JOB_QUERY_SPAN_TOO_LARGE",
                    "查询日期跨度最多 31 天（§4.2）：" + dateFrom + " ~ " + dateTo);
        }
        return new LocalDate[] {dateFrom, dateTo};
    }

    /** 分页参数钳制：page ≥ 1，pageSize 1..200。 */
    public static PageRequest clampPage(int page, int pageSize) {
        PageRequest pageRequest = new PageRequest();
        pageRequest.setPage(Math.max(page, 1));
        pageRequest.setPageSize(Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE));
        return pageRequest;
    }

    /** status 文本转 BatchStatus 枚举：空为不过滤，非法值 400 统一错误体。 */
    public static BatchStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return BatchStatus.valueOf(status);
        } catch (IllegalArgumentException e) {
            throw BizException.badRequest("COMMON_INVALID_ARGUMENT",
                    "status 取值非法：" + status + "（可选 PENDING/RUNNING/SUCCEEDED/FAILED/INTERRUPTED）");
        }
    }

    /** status 文本转 BatchItemStatus 枚举（工单 09b 逐条明细过滤）：空为不过滤，非法值 400 统一错误体。 */
    public static BatchItemStatus parseItemStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return BatchItemStatus.valueOf(status);
        } catch (IllegalArgumentException e) {
            throw BizException.badRequest("COMMON_INVALID_ARGUMENT",
                    "status 取值非法：" + status + "（可选 PENDING/SUCCEEDED/FAILED/SKIPPED）");
        }
    }
}
