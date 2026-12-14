package com.fmp.accounting.masterdata.api;

import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.masterdata.service.VoucherTemplateService;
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

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 凭证表端点契约测试（P2-04）：头分页/创建/更新/删除 + 字段行子资源、请求体校验、统一错误体。
 */
@WebMvcTest(controllers = VoucherTemplateController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class VoucherTemplateControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private VoucherTemplateService voucherTemplateService;

    @Test
    void 分页响应包裹totalPagePageSizeList() throws Exception {
        var item = new VoucherTemplateResponse(1L, "PAY_VOUCHER", "付款凭证", null, "DRAFT",
                LocalDate.of(2026, 1, 1), null, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(voucherTemplateService.page(isNull(), isNull(), isNull(), isNull(), any()))
                .thenReturn(new PageResponse<>(57, 1, 20, List.of(item)));

        mockMvc.perform(get("/api/v1/voucher-templates"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(57))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].code").value("PAY_VOUCHER"))
                .andExpect(jsonPath("$.list[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.list[0].rowVersion").value(0));
    }

    // ===== 列表排序契约（ADR-0010）=====

    @Test
    void 排序参数命中白名单透传service_仅sortField默认升序() throws Exception {
        when(voucherTemplateService.page(any(), any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/voucher-templates")
                        .param("sortField", "status").param("sortOrder", "desc"))
                .andExpect(status().isOk());
        verify(voucherTemplateService).page(isNull(), isNull(), eq("status"), eq("desc"), any());

        mockMvc.perform(get("/api/v1/voucher-templates").param("sortField", "rowVersion"))
                .andExpect(status().isOk());
        verify(voucherTemplateService).page(isNull(), isNull(), eq("rowVersion"), eq("asc"), any());
    }

    @Test
    void 非法sortField返回400统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/voucher-templates").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MD_SORT_FIELD_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 仅sortOrder缺失sortField返回400() throws Exception {
        mockMvc.perform(get("/api/v1/voucher-templates").param("sortOrder", "desc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MD_SORT_FIELD_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 非法sortOrder返回400统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/voucher-templates")
                        .param("sortField", "code").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MD_SORT_ORDER_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 排序白名单与OpenAPI枚举一致() throws Exception {
        // 契约兜底：@Schema(allowableValues) 枚举与运行时白名单（ListSortSupport）一致
        var method = VoucherTemplateController.class.getMethod("page",
                String.class, String.class, String.class, String.class, PageRequest.class);
        var allowableValues = new ArrayList<List<String>>();
        for (var p : method.getParameters()) {
            var param = p.getAnnotation(io.swagger.v3.oas.annotations.Parameter.class);
            if (param != null && param.schema() != null
                    && param.schema().allowableValues() != null && param.schema().allowableValues().length > 0) {
                allowableValues.add(List.of(param.schema().allowableValues()));
            }
        }
        assertThat(allowableValues).contains(
                VoucherTemplateController.VOUCHER_TEMPLATE_SORT_FIELDS,
                List.of("asc", "desc"));
    }

    @Test
    void 创建缺effectiveFrom返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/voucher-templates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_VOUCHER\",\"name\":\"付款凭证\",\"requestId\":\"req-test-001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.effectiveFrom").isString());
    }

    @Test
    void 创建返回201() throws Exception {
        var created = new VoucherTemplateResponse(1L, "PAY_VOUCHER", "付款凭证", null, "DRAFT",
                LocalDate.of(2026, 1, 1), null, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(voucherTemplateService.create(any())).thenReturn(created);

        mockMvc.perform(post("/api/v1/voucher-templates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_VOUCHER\",\"name\":\"付款凭证\",\"effectiveFrom\":\"2026-01-01\",\"requestId\":\"req-test-001\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("PAY_VOUCHER"))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void 编码冲突返回409统一错误体() throws Exception {
        when(voucherTemplateService.create(any()))
                .thenThrow(BizException.conflict("MD_VOUCHER_TEMPLATE_CODE_DUPLICATED", "凭证表编码已存在：PAY_VOUCHER"));

        mockMvc.perform(post("/api/v1/voucher-templates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_VOUCHER\",\"name\":\"付款凭证\",\"effectiveFrom\":\"2026-01-01\",\"requestId\":\"req-test-001\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MD_VOUCHER_TEMPLATE_CODE_DUPLICATED"));
    }

    @Test
    void 更新缺rowVersion返回统一错误体() throws Exception {
        mockMvc.perform(put("/api/v1/voucher-templates/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_VOUCHER\",\"name\":\"付款凭证\",\"effectiveFrom\":\"2026-01-01\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.rowVersion").isString());
    }

    @Test
    void 删除凭证表返回204() throws Exception {
        mockMvc.perform(delete("/api/v1/voucher-templates/1"))
                .andExpect(status().isNoContent());
        verify(voucherTemplateService).delete(1L);
    }

    @Test
    void 凭证表不存在返回404统一错误体() throws Exception {
        when(voucherTemplateService.get(999L))
                .thenThrow(BizException.notFound("MD_VOUCHER_TEMPLATE_NOT_FOUND", "凭证表不存在：id=999"));

        mockMvc.perform(get("/api/v1/voucher-templates/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MD_VOUCHER_TEMPLATE_NOT_FOUND"));
    }

    @Test
    void 查询字段行列表返回数组结构() throws Exception {
        var field = new VoucherTemplateFieldResponse(10L, 1L, "VALUE1", "金额", "DECIMAL",
                true, null, 2, "SUM", true, 10, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(voucherTemplateService.listFields(1L)).thenReturn(List.of(field));

        mockMvc.perform(get("/api/v1/voucher-templates/1/fields"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fieldCode").value("VALUE1"))
                .andExpect(jsonPath("$[0].fieldType").value("DECIMAL"))
                .andExpect(jsonPath("$[0].precision").value(2))
                .andExpect(jsonPath("$[0].reversalFlag").value(true))
                .andExpect(jsonPath("$[0].rowVersion").value(0));
    }

    @Test
    void 新增字段行返回201() throws Exception {
        var field = new VoucherTemplateFieldResponse(10L, 1L, "VALUE1", "金额", "DECIMAL",
                true, null, 2, "SUM", true, 10, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(voucherTemplateService.addField(eq(1L), any())).thenReturn(field);

        mockMvc.perform(post("/api/v1/voucher-templates/1/fields")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldCode\":\"VALUE1\",\"fieldName\":\"金额\",\"fieldType\":\"DECIMAL\",\"precision\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fieldCode").value("VALUE1"))
                .andExpect(jsonPath("$.fieldType").value("DECIMAL"));
    }

    @Test
    void 新增字段行缺fieldType返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/voucher-templates/1/fields")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldCode\":\"VALUE1\",\"fieldName\":\"金额\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.fieldType").isString());
    }

    @Test
    void 更新字段行缺rowVersion返回统一错误体() throws Exception {
        mockMvc.perform(put("/api/v1/voucher-templates/1/fields/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldCode\":\"VALUE1\",\"fieldName\":\"金额\",\"fieldType\":\"DECIMAL\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.rowVersion").isString());
    }

    @Test
    void 删除字段行返回204() throws Exception {
        mockMvc.perform(delete("/api/v1/voucher-templates/1/fields/10"))
                .andExpect(status().isNoContent());
        verify(voucherTemplateService).deleteField(1L, 10L);
    }

    @Test
    void 字段行校验失败返回422统一错误体与完整明细() throws Exception {
        when(voucherTemplateService.addField(eq(1L), any()))
                .thenThrow(BizException.unprocessable("MD_VOUCHER_TEMPLATE_FIELD_INVALID",
                        "凭证表字段行校验失败",
                        Map.of("errors", List.of(Map.of(
                                "fieldCode", "VALUE1",
                                "rule", "DECIMAL_PRECISION_REQUIRED",
                                "message", "DECIMAL 类型字段须配置精度 precision")))));

        mockMvc.perform(post("/api/v1/voucher-templates/1/fields")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldCode\":\"VALUE1\",\"fieldName\":\"金额\",\"fieldType\":\"DECIMAL\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MD_VOUCHER_TEMPLATE_FIELD_INVALID"))
                .andExpect(jsonPath("$.details.errors[0].fieldCode").value("VALUE1"))
                .andExpect(jsonPath("$.details.errors[0].rule").value("DECIMAL_PRECISION_REQUIRED"));
    }

    @Test
    void 创建有效期倒置返回400统一错误体() throws Exception {
        when(voucherTemplateService.create(any()))
                .thenThrow(BizException.badRequest("MD_VOUCHER_TEMPLATE_INVALID_PERIOD",
                        "有效期须满足 effectiveFrom <= effectiveTo"));

        mockMvc.perform(post("/api/v1/voucher-templates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_VOUCHER\",\"name\":\"付款凭证\","
                                + "\"effectiveFrom\":\"2027-01-01\",\"effectiveTo\":\"2026-01-01\","
                                + "\"requestId\":\"req-test-001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MD_VOUCHER_TEMPLATE_INVALID_PERIOD"));
    }
}
