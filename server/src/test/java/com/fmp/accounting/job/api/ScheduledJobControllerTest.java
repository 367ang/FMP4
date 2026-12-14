package com.fmp.accounting.job.api;

import com.fmp.accounting.job.domain.ScheduledJob;
import com.fmp.accounting.job.service.ScheduledJobService;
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

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 计划任务端点契约测试（工单 09，S1 HTTP 边界）：分页包裹、创建/更新/启停/run-now、
 * 统一错误体（400 Cron 非法、409 编码重复/版本冲突、404 不存在）。
 */
@WebMvcTest(controllers = ScheduledJobController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class ScheduledJobControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ScheduledJobService scheduledJobService;

    private ScheduledJob job(long id, String jobCode) {
        ScheduledJob j = new ScheduledJob();
        j.setId(id);
        j.setJobCode(jobCode);
        j.setJobType("ACCOUNTING_GENERATION");
        j.setCron("0 0 1 * * *");
        j.setEnabled(true);
        j.setRowVersion(0);
        return j;
    }

    @Test
    void 列表返回分页包裹() throws Exception {
        var row = ScheduledJobResponse.from(job(1L, "ACCOUNTING_DAILY"));
        when(scheduledJobService.page(any(), any(), isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(new PageResponse<>(57, 1, 20, List.of(row)));

        mockMvc.perform(get("/api/v1/scheduled-jobs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(57))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].jobCode").value("ACCOUNTING_DAILY"))
                .andExpect(jsonPath("$.list[0].cron").value("0 0 1 * * *"))
                .andExpect(jsonPath("$.list[0].rowVersion").value(0));
    }

    @Test
    void 列表排序参数命中白名单透传service_非法返回400() throws Exception {
        when(scheduledJobService.page(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/scheduled-jobs")
                        .param("dateFrom", "2099-01-01").param("dateTo", "2099-01-31")
                        .param("sortField", "jobCode").param("sortOrder", "desc"))
                .andExpect(status().isOk());
        verify(scheduledJobService).page(any(), any(), eq("jobCode"), eq("desc"), eq(1), eq(20));

        mockMvc.perform(get("/api/v1/scheduled-jobs").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/scheduled-jobs").param("sortOrder", "asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/scheduled-jobs")
                        .param("sortField", "enabled").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_SORT_ORDER_INVALID"));
    }

    @Test
    void 创建返回201() throws Exception {
        when(scheduledJobService.create(any())).thenReturn(ScheduledJobResponse.from(job(9L, "JC_NEW")));

        mockMvc.perform(post("/api/v1/scheduled-jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jobCode":"JC_NEW","jobType":"ACCOUNTING_GENERATION","cron":"0 0 1 * * *"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(9))
                .andExpect(jsonPath("$.jobCode").value("JC_NEW"))
                .andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    void 创建Cron非法返回400统一错误体() throws Exception {
        when(scheduledJobService.create(any()))
                .thenThrow(BizException.badRequest("JOB_CRON_INVALID", "Cron 表达式非法：bad"));

        mockMvc.perform(post("/api/v1/scheduled-jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jobCode":"JC_NEW","jobType":"ACCOUNTING_GENERATION","cron":"bad"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_CRON_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 创建缺必填字段返回400() throws Exception {
        mockMvc.perform(post("/api/v1/scheduled-jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jobType":"ACCOUNTING_GENERATION"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.jobCode").isString());
    }

    @Test
    void 编码重复返回409统一错误体() throws Exception {
        when(scheduledJobService.create(any()))
                .thenThrow(BizException.conflict("JOB_JOB_CODE_DUPLICATED", "任务编码已存在：JC_NEW"));

        mockMvc.perform(post("/api/v1/scheduled-jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jobCode":"JC_NEW","jobType":"ACCOUNTING_GENERATION","cron":"0 0 1 * * *"}"""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOB_JOB_CODE_DUPLICATED"));
    }

    @Test
    void 更新版本冲突返回409统一错误体() throws Exception {
        when(scheduledJobService.update(eq(1L), any()))
                .thenThrow(BizException.conflict("JOB_VERSION_CONFLICT", "计划任务已被他人修改（rowVersion=0）"));

        mockMvc.perform(put("/api/v1/scheduled-jobs/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jobCode":"JC_NEW","jobType":"ACCOUNTING_GENERATION","cron":"0 0 1 * * *","rowVersion":0}"""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOB_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 启停版本冲突返回409统一错误体() throws Exception {
        when(scheduledJobService.setEnabled(eq(1L), anyBoolean(), anyInt()))
                .thenThrow(BizException.conflict("JOB_VERSION_CONFLICT", "计划任务已被他人修改（rowVersion=0）"));

        mockMvc.perform(put("/api/v1/scheduled-jobs/1/enabled")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"enabled":false,"rowVersion":0}"""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOB_VERSION_CONFLICT"));
    }

    @Test
    void 立即执行返回202与batchId() throws Exception {
        when(scheduledJobService.runNow(1L)).thenReturn(101L);

        mockMvc.perform(post("/api/v1/scheduled-jobs/1/run-now"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.batchId").value(101));
    }

    @Test
    void 详情不存在返回404统一错误体() throws Exception {
        when(scheduledJobService.getById(99L))
                .thenThrow(BizException.notFound("JOB_SCHEDULED_JOB_NOT_FOUND", "计划任务不存在：99"));

        mockMvc.perform(get("/api/v1/scheduled-jobs/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("JOB_SCHEDULED_JOB_NOT_FOUND"))
                .andExpect(jsonPath("$.message").isString());
    }
}
