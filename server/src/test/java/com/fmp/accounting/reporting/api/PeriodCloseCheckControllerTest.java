package com.fmp.accounting.reporting.api;

import com.fmp.accounting.reporting.service.PeriodCloseCheckService;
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
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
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
 * 关账检查端点契约测试（工单 14，S1 HTTP 边界）：202 创建响应 schema、列表分页包裹与参数透传、
 * 详情响应 schema（run + 快照摘要 + 六类计数）、逐项结果 schema、参数校验（period 非法 400
 * Bean Validation / 服务层 REPORT_PERIOD_INVALID / 范围超宽 / 颠倒）与 404 统一错误体。
 */
@WebMvcTest(controllers = PeriodCloseCheckController.class,
        excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class PeriodCloseCheckControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PeriodCloseCheckService periodCloseCheckService;

    // ------------------------------------------------------------- 创建（202 + {id, batchId}）

    @Test
    void 创建返回202与id_batchId_schema() throws Exception {
        when(periodCloseCheckService.create(any()))
                .thenReturn(new PeriodCloseCheckCreatedResponse(101L, 201L, "PENDING"));

        mockMvc.perform(post("/api/v1/period-close-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"period": "2099-01", "requestId": "cc-001", "createdBy": "fin-lead-01"}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(101))
                .andExpect(jsonPath("$.batchId").value(201))
                .andExpect(jsonPath("$.status").value("PENDING"));

        verify(periodCloseCheckService).create(new PeriodCloseCheckCreateRequest("2099-01", "cc-001", "fin-lead-01"));
    }

    @Test
    void 创建period非法返回400_BeanValidation() throws Exception {
        mockMvc.perform(post("/api/v1/period-close-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"period": "2099-13", "createdBy": "fin-lead-01"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"));
    }

    @Test
    void 创建period缺失或发起人缺失返回400() throws Exception {
        mockMvc.perform(post("/api/v1/period-close-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"createdBy": "fin-lead-01"}
                                """))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/period-close-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"period": "2099-01"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 创建服务层period校验失败返回REPORT_PERIOD_INVALID() throws Exception {
        // handler.validateParams 与 service 双层校验同码：直连批次创建入口与业务端点口径一致
        when(periodCloseCheckService.create(any())).thenThrow(
                BizException.badRequest("REPORT_PERIOD_INVALID", "period 须为 yyyy-MM 格式的合法自然月"));

        mockMvc.perform(post("/api/v1/period-close-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"period": "2099-01", "createdBy": "fin-lead-01"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_PERIOD_INVALID"));
    }

    // ------------------------------------------------------------- 列表

    @Test
    void 列表返回分页包裹与响应schema() throws Exception {
        when(periodCloseCheckService.page(eq("2099-01"), isNull(), isNull(), isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(new PageResponse<>(1, 1, 20, List.of(
                        new PeriodCloseCheckRow(101L, "2099-01", "cc-001", 201L, "HAS_EXCEPTIONS",
                                OffsetDateTime.parse("2099-01-31T10:00+08:00"),
                                OffsetDateTime.parse("2099-01-31T10:00:03+08:00"),
                                "fin-lead-01", OffsetDateTime.parse("2099-01-31T09:59+08:00")))));

        mockMvc.perform(get("/api/v1/period-close-checks").param("periodFrom", "2099-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].id").value(101))
                .andExpect(jsonPath("$.list[0].period").value("2099-01"))
                .andExpect(jsonPath("$.list[0].requestId").value("cc-001"))
                .andExpect(jsonPath("$.list[0].batchId").value(201))
                .andExpect(jsonPath("$.list[0].status").value("HAS_EXCEPTIONS"))
                .andExpect(jsonPath("$.list[0].startedAt").exists())
                .andExpect(jsonPath("$.list[0].finishedAt").exists())
                .andExpect(jsonPath("$.list[0].createdBy").value("fin-lead-01"))
                .andExpect(jsonPath("$.list[0].createdAt").exists());
    }

    @Test
    void 列表参数透传服务层() throws Exception {
        when(periodCloseCheckService.page(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResponse<>(0, 2, 50, List.of()));

        mockMvc.perform(get("/api/v1/period-close-checks")
                        .param("periodFrom", "2099-01")
                        .param("periodTo", "2099-01")
                        .param("status", "CHECK_PASSED")
                        .param("page", "2")
                        .param("pageSize", "50"))
                .andExpect(status().isOk());

        verify(periodCloseCheckService).page("2099-01", "2099-01", "CHECK_PASSED", null, null, 2, 50);
    }

    @Test
    void 列表范围超宽返回400统一错误体() throws Exception {
        when(periodCloseCheckService.page(any(), any(), any(), any(), any(), anyInt(), anyInt())).thenThrow(
                BizException.badRequest("REPORT_RANGE_TOO_WIDE", "查询期间跨度最多 1 个自然月（≤31 天口径）"));

        mockMvc.perform(get("/api/v1/period-close-checks")
                        .param("periodFrom", "2098-11").param("periodTo", "2099-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_TOO_WIDE"));
    }

    // ===== 列表排序契约（ADR-0010）=====

    @Test
    void 列表排序参数命中白名单透传service_仅sortField默认升序() throws Exception {
        when(periodCloseCheckService.page(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/period-close-checks")
                        .param("periodFrom", "2099-01").param("periodTo", "2099-01")
                        .param("sortField", "period").param("sortOrder", "desc"))
                .andExpect(status().isOk());
        verify(periodCloseCheckService).page("2099-01", "2099-01", null, "period", "desc", 1, 20);

        mockMvc.perform(get("/api/v1/period-close-checks")
                        .param("periodFrom", "2099-01").param("periodTo", "2099-01")
                        .param("sortField", "status"))
                .andExpect(status().isOk());
        verify(periodCloseCheckService).page("2099-01", "2099-01", null, "status", "asc", 1, 20);
    }

    @Test
    void 列表非法sortField返回400统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/period-close-checks")
                        .param("periodFrom", "2099-01").param("periodTo", "2099-01")
                        .param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_SORT_FIELD_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 列表仅sortOrder缺失sortField返回400() throws Exception {
        mockMvc.perform(get("/api/v1/period-close-checks")
                        .param("periodFrom", "2099-01").param("periodTo", "2099-01")
                        .param("sortOrder", "asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_SORT_FIELD_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 列表非法sortOrder返回400统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/period-close-checks")
                        .param("periodFrom", "2099-01").param("periodTo", "2099-01")
                        .param("sortField", "period").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_SORT_ORDER_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 列表排序白名单与OpenAPI枚举一致() throws Exception {
        // 契约兜底：@Schema(allowableValues) 枚举与运行时白名单（Controller 常量）一致
        var method = PeriodCloseCheckController.class.getMethod("list",
                String.class, String.class, String.class, String.class, String.class, Integer.class, Integer.class);
        var allowableValues = new ArrayList<List<String>>();
        for (var p : method.getParameters()) {
            var param = p.getAnnotation(io.swagger.v3.oas.annotations.Parameter.class);
            if (param != null && param.schema() != null
                    && param.schema().allowableValues() != null && param.schema().allowableValues().length > 0) {
                allowableValues.add(List.of(param.schema().allowableValues()));
            }
        }
        assertThat(allowableValues).contains(
                PeriodCloseCheckController.CLOSE_CHECK_RUN_SORT_FIELDS,
                List.of("asc", "desc"));
    }

    // ------------------------------------------------------------- 详情与逐项

    @Test
    void 详情返回run全量_快照摘要_六类计数schema() throws Exception {
        when(periodCloseCheckService.getById(101L)).thenReturn(new PeriodCloseCheckDetailResponse(
                101L, "2099-01", "cc-001", 201L, "HAS_EXCEPTIONS",
                OffsetDateTime.parse("2099-01-31T10:00+08:00"),
                OffsetDateTime.parse("2099-01-31T10:00:03+08:00"),
                "fin-lead-01", OffsetDateTime.parse("2099-01-31T09:59+08:00"),
                new PeriodCloseCheckSnapshotResponse("2099-01", "2099-01-01", "2099-01-31",
                        3L, 1L, 5L, 2L),
                List.of(new PeriodCloseCheckSummaryResponse("UNREVIEWED_VOUCHERS", 1L, 0L, 1L, 0L),
                        new PeriodCloseCheckSummaryResponse("UNGENERATED_RECORDS", 5L, 4L, 0L, 1L))));

        mockMvc.perform(get("/api/v1/period-close-checks/101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(101))
                .andExpect(jsonPath("$.period").value("2099-01"))
                .andExpect(jsonPath("$.batchId").value(201))
                .andExpect(jsonPath("$.status").value("HAS_EXCEPTIONS"))
                .andExpect(jsonPath("$.snapshot.period").value("2099-01"))
                .andExpect(jsonPath("$.snapshot.periodStart").value("2099-01-01"))
                .andExpect(jsonPath("$.snapshot.periodEnd").value("2099-01-31"))
                .andExpect(jsonPath("$.snapshot.voucherCount").value(3))
                .andExpect(jsonPath("$.snapshot.manualVoucherCount").value(1))
                .andExpect(jsonPath("$.snapshot.targetRecordCount").value(5))
                .andExpect(jsonPath("$.snapshot.interfaceLineCount").value(2))
                .andExpect(jsonPath("$.summaries[0].checkType").value("UNREVIEWED_VOUCHERS"))
                .andExpect(jsonPath("$.summaries[0].total").value(1))
                .andExpect(jsonPath("$.summaries[0].exception").value(1))
                .andExpect(jsonPath("$.summaries[1].advisory").value(1));
    }

    @Test
    void 详情运行不存在返回404统一错误体() throws Exception {
        when(periodCloseCheckService.getById(999L)).thenThrow(
                BizException.notFound("REPORT_CLOSE_CHECK_NOT_FOUND", "关账检查运行不存在：999"));

        mockMvc.perform(get("/api/v1/period-close-checks/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REPORT_CLOSE_CHECK_NOT_FOUND"));
    }

    @Test
    void 逐项结果返回六项schema_阻断与提示状态() throws Exception {
        when(periodCloseCheckService.getItems(101L)).thenReturn(List.of(
                new PeriodCloseCheckItemResponse("UNREVIEWED_VOUCHERS", "UNREVIEWED_VOUCHERS", "EXCEPTION",
                        "命中未复核手工凭证：#12 MAN-209901-000001（手工凭证）", 1L, 0L, 1L, 0L),
                new PeriodCloseCheckItemResponse("UNGENERATED_RECORDS", "UNGENERATED_RECORDS", "PASSED",
                        "提示（不阻断）：#51 CC-1（PAY_ORDER）", 5L, 4L, 0L, 1L)));

        mockMvc.perform(get("/api/v1/period-close-checks/101/items"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].checkType").value("UNREVIEWED_VOUCHERS"))
                .andExpect(jsonPath("$[0].itemKey").value("UNREVIEWED_VOUCHERS"))
                .andExpect(jsonPath("$[0].status").value("EXCEPTION"))
                .andExpect(jsonPath("$[0].resultMessage").value(
                        "命中未复核手工凭证：#12 MAN-209901-000001（手工凭证）"))
                .andExpect(jsonPath("$[0].exception").value(1))
                .andExpect(jsonPath("$[1].status").value("PASSED"))
                .andExpect(jsonPath("$[1].advisory").value(1))
                .andExpect(jsonPath("$[1].exception").value(0));
    }

    @Test
    void 逐项结果运行不存在返回404统一错误体() throws Exception {
        when(periodCloseCheckService.getItems(999L)).thenThrow(
                BizException.notFound("REPORT_CLOSE_CHECK_NOT_FOUND", "关账检查运行不存在：999"));

        mockMvc.perform(get("/api/v1/period-close-checks/999/items"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REPORT_CLOSE_CHECK_NOT_FOUND"));
    }
}
