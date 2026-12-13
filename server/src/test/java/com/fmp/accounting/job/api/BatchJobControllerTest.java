package com.fmp.accounting.job.api;

import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.service.BatchHandlerRegistry;
import com.fmp.accounting.job.service.BatchJobQueryService;
import com.fmp.accounting.job.service.BatchJobService;
import com.fmp.accounting.job.service.BatchRuntime;
import com.fmp.accounting.job.service.JobRunQueryService;
import com.fmp.accounting.job.domain.JobRun;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 批次与运行日志端点契约测试（工单 09，S1 HTTP 边界）：创建 jobType 校验、列表统计、
 * 详情补齐字段、重跑 404/409 统一错误体、运行日志列表、跨度超限 400。
 */
@WebMvcTest(controllers = {BatchJobController.class, JobRunController.class},
        excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class BatchJobControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private BatchJobService batchJobService;
    @MockitoBean
    private BatchJobQueryService batchJobQueryService;
    @MockitoBean
    private JobRunQueryService jobRunQueryService;
    @MockitoBean
    private BatchHandlerRegistry handlerRegistry;

    private JobRun run(long id, long batchId, String status, String errorMessage) {
        JobRun r = new JobRun();
        r.setId(id);
        r.setBatchId(batchId);
        r.setWorkerId("worker-1");
        r.setStatus(status);
        r.setStartedAt(OffsetDateTime.now());
        r.setFinishedAt(OffsetDateTime.now());
        r.setErrorMessage(errorMessage);
        return r;
    }

    private BatchJob job(long id, BatchStatus status) {
        BatchJob j = new BatchJob();
        j.setId(id);
        j.setJobType("ACCOUNTING_GENERATION");
        j.setStatus(status);
        j.setRetryCount(0);
        return j;
    }

    @Test
    void 创建非法jobType返回400统一错误体() throws Exception {
        when(handlerRegistry.isRegistered("NO_SUCH_TYPE")).thenReturn(false);

        mockMvc.perform(post("/api/v1/batch-jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jobType":"NO_SUCH_TYPE"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_TYPE_NOT_REGISTERED"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 创建已注册jobType返回202() throws Exception {
        when(handlerRegistry.isRegistered("ACCOUNTING_GENERATION")).thenReturn(true);
        when(batchJobService.createBatch(eq("ACCOUNTING_GENERATION"), any(), any()))
                .thenReturn(job(101L, BatchStatus.PENDING));

        mockMvc.perform(post("/api/v1/batch-jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jobType":"ACCOUNTING_GENERATION","params":"{\\"k\\":1}"}"""))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(101))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void 批次列表返回分页与统计() throws Exception {
        var row = new BatchJobListResponse(101L, "ACCOUNTING_GENERATION", BatchStatus.SUCCEEDED, 0,
                null, null, OffsetDateTime.now(), OffsetDateTime.now(), OffsetDateTime.now(), OffsetDateTime.now(),
                new BatchRuntime.ItemStatistics(0, 2, 0, 0));
        when(batchJobQueryService.page(any(), any(), any(), any(), isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(new PageResponse<>(1, 1, 20, List.of(row)));

        mockMvc.perform(get("/api/v1/batch-jobs")
                        .param("jobType", "ACCOUNTING_GENERATION")
                        .param("status", "SUCCEEDED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].id").value(101))
                .andExpect(jsonPath("$.list[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.list[0].itemStatistics.succeeded").value(2))
                .andExpect(jsonPath("$.list[0].itemStatistics.failed").value(0));
    }

    @Test
    void 批次列表跨度超限返回400() throws Exception {
        when(batchJobQueryService.page(any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenThrow(BizException.badRequest("JOB_QUERY_SPAN_TOO_LARGE",
                        "查询日期跨度最多 31 天（§4.2）：2026-01-01 ~ 2026-03-01"));

        mockMvc.perform(get("/api/v1/batch-jobs")
                        .param("dateFrom", "2026-01-01")
                        .param("dateTo", "2026-03-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_QUERY_SPAN_TOO_LARGE"));
    }

    @Test
    void 批次详情返回统计与最近运行() throws Exception {
        var run = run(55L, 101L, "SUCCEEDED", null);
        var detail = new BatchJobDetailResponse(101L, "ACCOUNTING_GENERATION", BatchStatus.SUCCEEDED,
                "{\"k\":1}", 0, null, null, OffsetDateTime.now(), OffsetDateTime.now(),
                OffsetDateTime.now(), OffsetDateTime.now(),
                new BatchRuntime.ItemStatistics(0, 2, 0, 0), JobRunResponse.from(run));
        when(batchJobQueryService.getDetail(101L)).thenReturn(detail);

        mockMvc.perform(get("/api/v1/batch-jobs/101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(101))
                .andExpect(jsonPath("$.params").value("{\"k\":1}"))
                .andExpect(jsonPath("$.itemStatistics.succeeded").value(2))
                .andExpect(jsonPath("$.latestRun.workerId").value("worker-1"))
                .andExpect(jsonPath("$.latestRun.status").value("SUCCEEDED"));
    }

    @Test
    void 批次详情不存在返回404统一错误体() throws Exception {
        when(batchJobQueryService.getDetail(99L))
                .thenThrow(BizException.notFound("JOB_BATCH_NOT_FOUND", "批次不存在：99"));

        mockMvc.perform(get("/api/v1/batch-jobs/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("JOB_BATCH_NOT_FOUND"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 不可重跑返回409统一错误体() throws Exception {
        when(batchJobService.getById(101L)).thenReturn(job(101L, BatchStatus.RUNNING));
        when(batchJobService.rerun(101L)).thenReturn(false);

        mockMvc.perform(post("/api/v1/batch-jobs/101/rerun"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOB_BATCH_NOT_RERUNNABLE"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 重跑批次不存在返回404统一错误体() throws Exception {
        when(batchJobService.getById(99L)).thenReturn(null);

        mockMvc.perform(post("/api/v1/batch-jobs/99/rerun"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("JOB_BATCH_NOT_FOUND"));
    }

    @Test
    void 运行日志列表返回分页包裹() throws Exception {
        var run = run(55L, 101L, "FAILED", "存在处理失败的明细");
        when(jobRunQueryService.page(any(), any(), any(), any(), isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(new PageResponse<>(1, 1, 20, List.of(run)));

        mockMvc.perform(get("/api/v1/job-runs")
                        .param("batchId", "101")
                        .param("status", "FAILED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].batchId").value(101))
                .andExpect(jsonPath("$.list[0].workerId").value("worker-1"))
                .andExpect(jsonPath("$.list[0].status").value("FAILED"))
                .andExpect(jsonPath("$.list[0].errorMessage").isString());
    }

    // ===== 列表排序契约（ADR-0010）=====

    @Test
    void 批次列表排序参数命中白名单透传service_非法返回400() throws Exception {
        when(batchJobQueryService.page(any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/batch-jobs")
                        .param("dateFrom", "2099-01-01").param("dateTo", "2099-01-31")
                        .param("sortField", "jobType").param("sortOrder", "desc"))
                .andExpect(status().isOk());
        verify(batchJobQueryService).page(isNull(), isNull(), any(), any(), eq("jobType"), eq("desc"), eq(1), eq(20));

        mockMvc.perform(get("/api/v1/batch-jobs")
                        .param("dateFrom", "2099-01-01").param("dateTo", "2099-01-31")
                        .param("sortField", "createdAt"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/batch-jobs").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/batch-jobs").param("sortOrder", "asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/batch-jobs")
                        .param("sortField", "status").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_SORT_ORDER_INVALID"));
    }

    @Test
    void 运行日志列表排序参数命中白名单透传service_非法返回400() throws Exception {
        when(jobRunQueryService.page(any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/job-runs")
                        .param("dateFrom", "2099-01-01").param("dateTo", "2099-01-31")
                        .param("sortField", "status").param("sortOrder", "asc"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/job-runs").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/job-runs").param("sortOrder", "desc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_SORT_FIELD_INVALID"));
    }
}
