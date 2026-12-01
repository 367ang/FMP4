package com.fmp.accounting.reporting.api;

import com.fmp.accounting.reporting.service.SubjectBalanceReportService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.XlsxExportSupport;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 科目余额表端点契约测试（工单 03，S1 HTTP 边界；工单 04 增导出）：分页包裹、响应 schema 字段、
 * 参数校验失败返回 400 统一错误体（dimension/level 非法、范围越界）；导出端点参数透传、
 * Content-Disposition（文件名含报表名与期间）与超限 422 统一错误体。
 * 行数上限经 @DynamicPropertySource 调低为 1 以覆盖 422。
 */
@WebMvcTest(controllers = SubjectBalanceReportController.class,
        excludeAutoConfiguration = MybatisAutoConfiguration.class)
@Import(XlsxExportSupport.class)
@AutoConfigureMockMvc(addFilters = false)
class SubjectBalanceReportControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SubjectBalanceReportService subjectBalanceReportService;

    @DynamicPropertySource
    static void exportProps(DynamicPropertyRegistry r) {
        r.add("fmp.export.max-rows", () -> "1");
    }

    private SubjectBalanceRow row(String period) {
        return new SubjectBalanceRow(11L, "1002.01", "银行存款—工行", 3,
                "1002", "银行存款", "1002.01", "银行存款—工行",
                "CNY", period, "DEBIT", "1000.00", "500.00", "200.00",
                "CREDIT", "1300.00");
    }

    @Test
    void 列表返回分页包裹与响应schema() throws Exception {
        when(subjectBalanceReportService.page(any(), any(), any(), any(), any(), any(), eq(1), eq(20)))
                .thenReturn(new PageResponse<>(1, 1, 20, List.of(row("2026-01"))));

        mockMvc.perform(get("/api/v1/reports/subject-balances"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].subjectId").value(11))
                .andExpect(jsonPath("$.list[0].subjectCode").value("1002.01"))
                .andExpect(jsonPath("$.list[0].subjectName").value("银行存款—工行"))
                .andExpect(jsonPath("$.list[0].level").value(3))
                .andExpect(jsonPath("$.list[0].rootCode").value("1002"))
                .andExpect(jsonPath("$.list[0].rootName").value("银行存款"))
                .andExpect(jsonPath("$.list[0].parentCode").value("1002.01"))
                .andExpect(jsonPath("$.list[0].currency").value("CNY"))
                .andExpect(jsonPath("$.list[0].period").value("2026-01"))
                .andExpect(jsonPath("$.list[0].openingDirection").value("DEBIT"))
                .andExpect(jsonPath("$.list[0].openingAmount").value("1000.00"))
                .andExpect(jsonPath("$.list[0].debitAmount").value("500.00"))
                .andExpect(jsonPath("$.list[0].creditAmount").value("200.00"))
                .andExpect(jsonPath("$.list[0].closingDirection").value("CREDIT"))
                .andExpect(jsonPath("$.list[0].closingAmount").value("1300.00"));
    }

    @Test
    void 查询参数透传服务层_缺省走服务层默认() throws Exception {
        when(subjectBalanceReportService.page(any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/reports/subject-balances")
                        .param("dimension", "DAY")
                        .param("from", "2026-01-01")
                        .param("to", "2026-01-31")
                        .param("level", "2")
                        .param("subjectCode", "1002")
                        .param("currency", "CNY")
                        .param("page", "2")
                        .param("pageSize", "50"))
                .andExpect(status().isOk());

        verify(subjectBalanceReportService).page("DAY", "2026-01-01", "2026-01-31",
                2, "1002", "CNY", 2, 50);
    }

    @Test
    void dimension非法返回400统一错误体() throws Exception {
        when(subjectBalanceReportService.page(any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenThrow(BizException.badRequest("REPORT_DIMENSION_INVALID", "dimension 仅支持 DAY / MONTH：WEEK"));

        mockMvc.perform(get("/api/v1/reports/subject-balances").param("dimension", "WEEK"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_DIMENSION_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void level非法返回400统一错误体() throws Exception {
        when(subjectBalanceReportService.page(any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenThrow(BizException.badRequest("REPORT_LEVEL_INVALID", "level 仅支持 1/2/3：4"));

        mockMvc.perform(get("/api/v1/reports/subject-balances").param("level", "4"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_LEVEL_INVALID"));
    }

    @Test
    void 范围越界返回400统一错误体() throws Exception {
        when(subjectBalanceReportService.page(any(), any(), any(), any(), isNull(), isNull(), anyInt(), anyInt()))
                .thenThrow(BizException.badRequest("REPORT_RANGE_TOO_WIDE", "日维度范围最多 31 天"));

        mockMvc.perform(get("/api/v1/reports/subject-balances")
                        .param("dimension", "DAY")
                        .param("from", "2026-01-01")
                        .param("to", "2026-03-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_TOO_WIDE"))
                .andExpect(jsonPath("$.message").isString());
    }

    // ------------------------------------------------------------- 导出（工单 04）

    @Test
    void 导出参数透传与响应头文件名含报表名与期间() throws Exception {
        when(subjectBalanceReportService.exportRows("DAY", "2026-01-01", "2026-01-31", 2, "1002", "CNY"))
                .thenReturn(new SubjectBalanceExport(List.of(row("2026-01-01")), "2026-01-01", "2026-01-31"));

        MvcResult async = mockMvc.perform(get("/api/v1/reports/subject-balances/export")
                        .param("dimension", "DAY")
                        .param("from", "2026-01-01")
                        .param("to", "2026-01-31")
                        .param("level", "2")
                        .param("subjectCode", "1002")
                        .param("currency", "CNY"))
                .andExpect(request().asyncStarted())
                .andReturn();
        MvcResult mvc = mockMvc.perform(asyncDispatch(async))
                .andExpect(status().isOk())
                .andReturn();

        // Content-Disposition（RFC 5987 filename*）：文件名含报表名与解析后期间
        assertThat(mvc.getResponse().getHeader("Content-Disposition"))
                .startsWith("attachment; filename*=UTF-8''")
                .contains(URLEncoder.encode("科目余额表_2026-01-01_2026-01-31.xlsx", StandardCharsets.UTF_8));
        assertThat(mvc.getResponse().getContentType()).contains(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        verify(subjectBalanceReportService).writeExport(any(), eq(List.of(row("2026-01-01"))));
    }

    @Test
    void 导出超限返回422统一错误体() throws Exception {
        // 上限调低为 1：2 行触发 422
        when(subjectBalanceReportService.exportRows(any(), any(), any(), any(), isNull(), isNull()))
                .thenReturn(new SubjectBalanceExport(List.of(row("2026-01"), row("2026-02")), "2026-01", "2026-02"));

        mockMvc.perform(get("/api/v1/reports/subject-balances/export"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REPORT_EXPORT_TOO_LARGE"))
                .andExpect(jsonPath("$.details.total").value(2))
                .andExpect(jsonPath("$.details.maxRows").value(1));
    }

    @Test
    void 导出范围越界返回400统一错误体() throws Exception {
        when(subjectBalanceReportService.exportRows(any(), any(), any(), any(), isNull(), isNull()))
                .thenThrow(BizException.badRequest("REPORT_RANGE_TOO_WIDE", "日维度范围最多 31 天"));

        mockMvc.perform(get("/api/v1/reports/subject-balances/export")
                        .param("dimension", "DAY")
                        .param("from", "2026-01-01")
                        .param("to", "2026-03-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_TOO_WIDE"));
    }
}
