package com.fmp.accounting.reporting.api;

import com.fmp.accounting.reporting.service.ReconciliationReportService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 业财对账端点契约测试（工单 12，S1 HTTP 边界）：分页包裹、响应 schema 字段、
 * 参数透传与缺省、参数校验失败返回 400 统一错误体（event 必填、跨度 >31 天、
 * 颠倒、非法日期、diffType 枚举、事件无快照 404）。
 */
@WebMvcTest(controllers = ReconciliationReportController.class,
        excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class ReconciliationReportControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReconciliationReportService reconciliationReportService;

    @MockitoBean
    private com.fmp.accounting.shared.support.XlsxExportSupport xlsxExportSupport;

    private ReconciliationRow row() {
        return new ReconciliationRow(201L, "PAY20261101001", "2099-01-15", "GENERATED", "已记账",
                "NONE", false, null, "SYS-209901-000001", "2099-01-15",
                "100.00", "100.00", "0.00", List.of(new ReconciliationDiffItem("TARGET_VOUCHER_MISMATCH", false)),
                "100.00", "100.00", "90.00", "10.00", "CNY", "CNY",
                31L, "PAY_ORDER", 3001L, false, null, null);
    }

    @Test
    void 列表返回分页包裹与响应schema() throws Exception {
        when(reconciliationReportService.page(eq(101L), any(), any(), isNull(), isNull(), isNull(), isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(new PageResponse<>(1, 1, 20, List.of(row())));

        mockMvc.perform(get("/api/v1/reports/reconciliation").param("eventId", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].targetRecordId").value(201))
                .andExpect(jsonPath("$.list[0].bizNo").value("PAY20261101001"))
                .andExpect(jsonPath("$.list[0].accountingDate").value("2099-01-15"))
                .andExpect(jsonPath("$.list[0].accountingStatus").value("GENERATED"))
                .andExpect(jsonPath("$.list[0].accountingStatusLabel").value("已记账"))
                .andExpect(jsonPath("$.list[0].reversalStatus").value("NONE"))
                .andExpect(jsonPath("$.list[0].rolledBack").value(false))
                .andExpect(jsonPath("$.list[0].voucherNo").value("SYS-209901-000001"))
                .andExpect(jsonPath("$.list[0].voucherAccountingDate").value("2099-01-15"))
                .andExpect(jsonPath("$.list[0].debitAmount").value("100.00"))
                .andExpect(jsonPath("$.list[0].creditAmount").value("100.00"))
                .andExpect(jsonPath("$.list[0].netAmount").value("0.00"))
                .andExpect(jsonPath("$.list[0].diffTypes[0].type").value("TARGET_VOUCHER_MISMATCH"))
                .andExpect(jsonPath("$.list[0].diffTypes[0].advisory").value(false))
                .andExpect(jsonPath("$.list[0].businessValue").value("100.00"))
                .andExpect(jsonPath("$.list[0].anchorValue").value("100.00"))
                .andExpect(jsonPath("$.list[0].voucherValue").value("90.00"))
                .andExpect(jsonPath("$.list[0].varianceAmount").value("10.00"))
                .andExpect(jsonPath("$.list[0].businessCurrency").value("CNY"))
                .andExpect(jsonPath("$.list[0].anchorCurrency").value("CNY"))
                .andExpect(jsonPath("$.list[0].sourceLineId").value(31))
                .andExpect(jsonPath("$.list[0].interfaceCode").value("PAY_ORDER"))
                .andExpect(jsonPath("$.list[0].voucherId").value(3001))
                .andExpect(jsonPath("$.list[0].manualVoucher").value(false))
                .andExpect(jsonPath("$.list[0].createdBy").doesNotExist())
                .andExpect(jsonPath("$.list[0].reviewStatus").doesNotExist());
    }

    @Test
    void 查询参数透传服务层_缺省走服务层默认() throws Exception {
        when(reconciliationReportService.page(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/reports/reconciliation")
                        .param("eventId", "101")
                        .param("dateFrom", "2099-01-01")
                        .param("dateTo", "2099-01-31")
                        .param("bizNo", "PAY20261101001")
                        .param("batchId", "1001")
                        .param("status", "GENERATED")
                        .param("diffType", "UNBALANCED")
                        .param("currency", "CNY")
                        .param("page", "2")
                        .param("pageSize", "50"))
                .andExpect(status().isOk());

        verify(reconciliationReportService).page(101L, "2099-01-01", "2099-01-31",
                "PAY20261101001", 1001L, "GENERATED", "UNBALANCED", "CNY", 2, 50);
    }

    @Test
    void 手工凭证行响应schema_财务自录来源域() throws Exception {
        ReconciliationRow manual = new ReconciliationRow(null, null, "2099-01-15", "MANUAL_SOURCE",
                "财务自录", "NONE", false, null, "MAN-209901-000001", "2099-01-15",
                "500.00", "500.00", "0.00", List.of(),
                null, null, null, null, null, null,
                null, null, 3002L, true, "it-core", "PENDING");
        when(reconciliationReportService.page(eq(101L), any(), any(), isNull(), isNull(), isNull(), isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(new PageResponse<>(1, 1, 20, List.of(manual)));

        mockMvc.perform(get("/api/v1/reports/reconciliation").param("eventId", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list[0].manualVoucher").value(true))
                .andExpect(jsonPath("$.list[0].accountingStatusLabel").value("财务自录"))
                .andExpect(jsonPath("$.list[0].createdBy").value("it-core"))
                .andExpect(jsonPath("$.list[0].reviewStatus").value("PENDING"))
                .andExpect(jsonPath("$.list[0].voucherNo").value("MAN-209901-000001"));
    }

    @Test
    void 借贷不平差异类型行响应schema() throws Exception {
        // UNBALANCED 为防御性差异类型（V29 触发器兜底下正常不出现，出现即 S1）——
        // 契约层验证该差异类型可随行输出（字段与其它差异类型同构）
        ReconciliationRow unbalanced = new ReconciliationRow(202L, "PAY20261101002", "2099-01-15",
                "GENERATED", "已记账", "NONE", false, null, "SYS-209901-000002", "2099-01-15",
                "150.00", "100.00", "50.00", List.of(new ReconciliationDiffItem("UNBALANCED", false),
                new ReconciliationDiffItem("CURRENCY_MISMATCH", false)),
                null, "100.00", "150.00", null, null, "CNY",
                null, null, null, false, null, null);
        when(reconciliationReportService.page(eq(101L), any(), any(), isNull(), isNull(), isNull(), isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(new PageResponse<>(1, 1, 20, List.of(unbalanced)));

        mockMvc.perform(get("/api/v1/reports/reconciliation").param("eventId", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list[0].diffTypes[0].type").value("UNBALANCED"))
                .andExpect(jsonPath("$.list[0].diffTypes[1].type").value("CURRENCY_MISMATCH"))
                .andExpect(jsonPath("$.list[0].netAmount").value("50.00"));
    }

    // ------------------------------------------------------------- 参数校验（400/404）

    @Test
    void 导出参数透传服务层() throws Exception {
        when(reconciliationReportService.exportRows(eq(101L), eq("2099-01-01"), eq("2099-01-31"),
                eq("PAY20261101001"), eq(1001L), eq("GENERATED"), eq("UNBALANCED"), eq("CNY")))
                .thenReturn(List.of());
        when(reconciliationReportService.resolveExportRange("2099-01-01", "2099-01-31"))
                .thenReturn(new java.time.LocalDate[]{java.time.LocalDate.of(2099, 1, 1),
                        java.time.LocalDate.of(2099, 1, 31)});

        mockMvc.perform(get("/api/v1/reports/reconciliation/export")
                        .param("eventId", "101")
                        .param("dateFrom", "2099-01-01")
                        .param("dateTo", "2099-01-31")
                        .param("bizNo", "PAY20261101001")
                        .param("batchId", "1001")
                        .param("status", "GENERATED")
                        .param("diffType", "UNBALANCED")
                        .param("currency", "CNY"))
                .andExpect(status().isOk());

        verify(reconciliationReportService).exportRows(101L, "2099-01-01", "2099-01-31",
                "PAY20261101001", 1001L, "GENERATED", "UNBALANCED", "CNY");
    }

    @Test
    void 导出超限返回422统一错误体() throws Exception {
        when(reconciliationReportService.exportRows(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(BizException.unprocessable("REPORT_EXPORT_TOO_LARGE", "导出行数超过上限",
                        java.util.Map.of("total", 100001, "maxRows", 100000)));

        mockMvc.perform(get("/api/v1/reports/reconciliation/export").param("eventId", "101"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REPORT_EXPORT_TOO_LARGE"));
    }

    @Test
    void 缺事件返回400统一错误体() throws Exception {
        when(reconciliationReportService.page(isNull(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(BizException.badRequest("REPORT_EVENT_REQUIRED", "eventId 必填（对账按会计事件维度）"));

        mockMvc.perform(get("/api/v1/reports/reconciliation"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_EVENT_REQUIRED"));
    }

    @Test
    void 跨度超31天返回400统一错误体() throws Exception {
        when(reconciliationReportService.page(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(BizException.badRequest("REPORT_RANGE_TOO_WIDE", "日期范围最多 31 天"));

        mockMvc.perform(get("/api/v1/reports/reconciliation")
                        .param("eventId", "101")
                        .param("dateFrom", "2099-01-01").param("dateTo", "2099-02-28"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_TOO_WIDE"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 日期颠倒返回400统一错误体() throws Exception {
        when(reconciliationReportService.page(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(BizException.badRequest("REPORT_RANGE_REVERSED", "开始日期不能晚于结束日期"));

        mockMvc.perform(get("/api/v1/reports/reconciliation")
                        .param("eventId", "101")
                        .param("dateFrom", "2099-01-31").param("dateTo", "2099-01-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_REVERSED"));
    }

    @Test
    void 非法日期格式返回400统一错误体() throws Exception {
        when(reconciliationReportService.page(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(BizException.badRequest("REPORT_DATE_INVALID", "日期须为 yyyy-MM-dd"));

        mockMvc.perform(get("/api/v1/reports/reconciliation")
                        .param("eventId", "101")
                        .param("dateFrom", "2099/01/01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_DATE_INVALID"));
    }

    @Test
    void diffType枚举非法返回400统一错误体() throws Exception {
        when(reconciliationReportService.page(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(BizException.badRequest("REPORT_DIFF_TYPE_INVALID", "diffType 非法"));

        mockMvc.perform(get("/api/v1/reports/reconciliation")
                        .param("eventId", "101")
                        .param("diffType", "NO_SUCH"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_DIFF_TYPE_INVALID"));
    }

    @Test
    void status枚举非法返回400统一错误体() throws Exception {
        when(reconciliationReportService.page(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(BizException.badRequest("REPORT_STATUS_INVALID", "status 非法"));

        mockMvc.perform(get("/api/v1/reports/reconciliation")
                        .param("eventId", "101")
                        .param("status", "NO_SUCH"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_STATUS_INVALID"));
    }

    @Test
    void batchId非数字返回400() throws Exception {
        // Long 参数类型转换失败由 Spring 转 400（MethodArgumentTypeMismatchException）
        mockMvc.perform(get("/api/v1/reports/reconciliation")
                        .param("eventId", "101")
                        .param("batchId", "abc"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 事件无冻结快照返回404统一错误体() throws Exception {
        when(reconciliationReportService.page(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(BizException.notFound("REPORT_EVENT_NOT_FROZEN", "会计事件无冻结快照"));

        mockMvc.perform(get("/api/v1/reports/reconciliation").param("eventId", "999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REPORT_EVENT_NOT_FROZEN"));
    }
}
