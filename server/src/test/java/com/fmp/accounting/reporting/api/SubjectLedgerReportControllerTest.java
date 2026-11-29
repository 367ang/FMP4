package com.fmp.accounting.reporting.api;

import com.fmp.accounting.reporting.service.SubjectLedgerReportService;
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
 * 科目明细账端点契约测试（工单 05，S1 HTTP 边界）：分页包裹、响应 schema 字段、
 * 参数透传与缺省、参数校验失败返回 400 统一错误体；导出端点参数透传、
 * Content-Disposition（文件名含报表名与期间）与超限 422 统一错误体。
 * 行数上限经 @DynamicPropertySource 调低为 1 以覆盖 422。
 */
@WebMvcTest(controllers = SubjectLedgerReportController.class,
        excludeAutoConfiguration = MybatisAutoConfiguration.class)
@Import(XlsxExportSupport.class)
@AutoConfigureMockMvc(addFilters = false)
class SubjectLedgerReportControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SubjectLedgerReportService subjectLedgerReportService;

    @DynamicPropertySource
    static void exportProps(DynamicPropertyRegistry r) {
        r.add("fmp.export.max-rows", () -> "1");
    }

    private SubjectLedgerRow ledgerRow(String period) {
        return new SubjectLedgerRow(11L, "1002.01", "银行存款—工行",
                "1002", "银行存款", "1002.01", "银行存款—工行",
                "CNY", period, "DEBIT", "1000.00", "500.00", "200.00",
                "CREDIT", "1300.00");
    }

    private SubjectLedgerEntryRow entryRow(String date, String voucherNo) {
        return new SubjectLedgerEntryRow(date, voucherNo, "销售收款", "DEBIT", "500.00", "CNY", 33L);
    }

    @Test
    void 列表返回分页包裹与响应schema() throws Exception {
        when(subjectLedgerReportService.page(any(), any(), any(), any(), eq(1), eq(20)))
                .thenReturn(new PageResponse<>(1, 1, 20, List.of(ledgerRow("2026-01"))));

        mockMvc.perform(get("/api/v1/reports/subject-ledger"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].subjectId").value(11))
                .andExpect(jsonPath("$.list[0].subjectCode").value("1002.01"))
                .andExpect(jsonPath("$.list[0].subjectName").value("银行存款—工行"))
                .andExpect(jsonPath("$.list[0].rootCode").value("1002"))
                .andExpect(jsonPath("$.list[0].rootName").value("银行存款"))
                .andExpect(jsonPath("$.list[0].parentCode").value("1002.01"))
                .andExpect(jsonPath("$.list[0].parentName").value("银行存款—工行"))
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
        when(subjectLedgerReportService.page(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/reports/subject-ledger")
                        .param("monthFrom", "2026-01")
                        .param("monthTo", "2026-03")
                        .param("subjectCode", "1002")
                        .param("currency", "CNY")
                        .param("page", "2")
                        .param("pageSize", "50"))
                .andExpect(status().isOk());

        verify(subjectLedgerReportService).page("2026-01", "2026-03", "1002", "CNY", 2, 50);
    }

    @Test
    void 月范围越界返回400统一错误体() throws Exception {
        when(subjectLedgerReportService.page(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenThrow(BizException.badRequest("REPORT_RANGE_TOO_WIDE", "月维度范围最多 12 个连续月"));

        mockMvc.perform(get("/api/v1/reports/subject-ledger")
                        .param("monthFrom", "2026-01").param("monthTo", "2027-02"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_TOO_WIDE"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 月范围颠倒返回400统一错误体() throws Exception {
        when(subjectLedgerReportService.page(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenThrow(BizException.badRequest("REPORT_RANGE_REVERSED", "开始月份不能晚于结束月份"));

        mockMvc.perform(get("/api/v1/reports/subject-ledger")
                        .param("monthFrom", "2026-02").param("monthTo", "2026-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_REVERSED"));
    }

    @Test
    void 分录明细返回分页包裹与响应schema_参数透传() throws Exception {
        when(subjectLedgerReportService.pageEntries("1002.01", "2026-01", "CNY", 2, 50))
                .thenReturn(new PageResponse<>(1, 2, 50, List.of(entryRow("2026-01-15", "SYS-202601-000001"))));

        mockMvc.perform(get("/api/v1/reports/subject-ledger/entries")
                        .param("subjectCode", "1002.01")
                        .param("month", "2026-01")
                        .param("currency", "CNY")
                        .param("page", "2")
                        .param("pageSize", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.list[0].accountingDate").value("2026-01-15"))
                .andExpect(jsonPath("$.list[0].voucherNo").value("SYS-202601-000001"))
                .andExpect(jsonPath("$.list[0].summary").value("销售收款"))
                .andExpect(jsonPath("$.list[0].direction").value("DEBIT"))
                .andExpect(jsonPath("$.list[0].amount").value("500.00"))
                .andExpect(jsonPath("$.list[0].currency").value("CNY"))
                .andExpect(jsonPath("$.list[0].voucherId").value(33));
    }

    @Test
    void 分录明细缺科目编码返回400统一错误体() throws Exception {
        when(subjectLedgerReportService.pageEntries(isNull(), any(), isNull(), anyInt(), anyInt()))
                .thenThrow(BizException.badRequest("REPORT_SUBJECT_CODE_REQUIRED", "subjectCode 必填（三级科目编码）"));

        mockMvc.perform(get("/api/v1/reports/subject-ledger/entries").param("month", "2026-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_SUBJECT_CODE_REQUIRED"));
    }

    @Test
    void 分录明细缺月份返回400统一错误体() throws Exception {
        when(subjectLedgerReportService.pageEntries(any(), isNull(), isNull(), anyInt(), anyInt()))
                .thenThrow(BizException.badRequest("REPORT_MONTH_REQUIRED", "month 必填（yyyy-MM）"));

        mockMvc.perform(get("/api/v1/reports/subject-ledger/entries").param("subjectCode", "1002.01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_MONTH_REQUIRED"));
    }

    // ------------------------------------------------------------- 导出

    @Test
    void 导出参数透传与响应头文件名含报表名与期间() throws Exception {
        when(subjectLedgerReportService.exportRows("2026-01", "2026-02", "1002", "CNY"))
                .thenReturn(new SubjectLedgerExport(List.of(ledgerRow("2026-01")), "2026-01", "2026-02"));

        MvcResult async = mockMvc.perform(get("/api/v1/reports/subject-ledger/export")
                        .param("monthFrom", "2026-01")
                        .param("monthTo", "2026-02")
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
                .contains(URLEncoder.encode("科目明细账_2026-01_2026-02.xlsx", StandardCharsets.UTF_8));
        assertThat(mvc.getResponse().getContentType()).contains(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        verify(subjectLedgerReportService).writeExport(any(), eq(List.of(ledgerRow("2026-01"))));
    }

    @Test
    void 导出超限返回422统一错误体() throws Exception {
        // 上限调低为 1：2 行触发 422
        when(subjectLedgerReportService.exportRows(any(), any(), isNull(), isNull()))
                .thenReturn(new SubjectLedgerExport(List.of(ledgerRow("2026-01"), ledgerRow("2026-02")),
                        "2026-01", "2026-02"));

        mockMvc.perform(get("/api/v1/reports/subject-ledger/export"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REPORT_EXPORT_TOO_LARGE"))
                .andExpect(jsonPath("$.details.total").value(2))
                .andExpect(jsonPath("$.details.maxRows").value(1));
    }

    @Test
    void 导出范围越界返回400统一错误体() throws Exception {
        when(subjectLedgerReportService.exportRows(any(), any(), isNull(), isNull()))
                .thenThrow(BizException.badRequest("REPORT_RANGE_TOO_WIDE", "月维度范围最多 12 个连续月"));

        mockMvc.perform(get("/api/v1/reports/subject-ledger/export")
                        .param("monthFrom", "2026-01").param("monthTo", "2027-02"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_TOO_WIDE"));
    }
}
