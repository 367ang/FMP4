package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.service.MappingDefService;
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
import java.util.List;
import java.util.Map;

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
 * 映射定义端点契约测试（P2-12）：头分页/创建/更新/删除 + 映射行子资源、请求体校验、统一错误体。
 */
@WebMvcTest(controllers = MappingDefController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class MappingDefControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MappingDefService mappingDefService;

    @Test
    void 分页响应包裹totalPagePageSizeList() throws Exception {
        var item = new MappingDefResponse(1L, "PAY_ORDER_MAPPING", "付款单映射", "DRAFT",
                LocalDate.of(2026, 1, 1), null, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(mappingDefService.page(isNull(), isNull(), isNull(), isNull(), any()))
                .thenReturn(new PageResponse<>(57, 1, 20, List.of(item)));

        mockMvc.perform(get("/api/v1/mappings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(57))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].code").value("PAY_ORDER_MAPPING"))
                .andExpect(jsonPath("$.list[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.list[0].rowVersion").value(0));
    }

    @Test
    void 排序参数命中白名单透传service_非法返回400() throws Exception {
        when(mappingDefService.page(any(), any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/mappings")
                        .param("sortField", "name").param("sortOrder", "desc"))
                .andExpect(status().isOk());
        verify(mappingDefService).page(isNull(), isNull(), eq("name"), eq("desc"), any());
        mockMvc.perform(get("/api/v1/mappings").param("sortField", "code"))
                .andExpect(status().isOk());
        verify(mappingDefService).page(isNull(), isNull(), eq("code"), eq("asc"), any());

        mockMvc.perform(get("/api/v1/mappings").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RULE_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/mappings").param("sortOrder", "asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RULE_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/mappings")
                        .param("sortField", "code").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RULE_SORT_ORDER_INVALID"));
    }

    @Test
    void 创建缺effectiveFrom返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/mappings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_ORDER_MAPPING\",\"name\":\"付款单映射\",\"requestId\":\"req-test-001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.effectiveFrom").isString());
    }

    @Test
    void 创建返回201() throws Exception {
        var created = new MappingDefResponse(1L, "PAY_ORDER_MAPPING", "付款单映射", "DRAFT",
                LocalDate.of(2026, 1, 1), null, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(mappingDefService.create(any())).thenReturn(created);

        mockMvc.perform(post("/api/v1/mappings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_ORDER_MAPPING\",\"name\":\"付款单映射\",\"effectiveFrom\":\"2026-01-01\",\"requestId\":\"req-test-001\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("PAY_ORDER_MAPPING"))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void 编码冲突返回409统一错误体() throws Exception {
        when(mappingDefService.create(any()))
                .thenThrow(BizException.conflict("RULE_MAPPING_CODE_DUPLICATED", "映射编码已存在：PAY_ORDER_MAPPING"));

        mockMvc.perform(post("/api/v1/mappings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_ORDER_MAPPING\",\"name\":\"付款单映射\",\"effectiveFrom\":\"2026-01-01\",\"requestId\":\"req-test-001\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RULE_MAPPING_CODE_DUPLICATED"));
    }

    @Test
    void 更新缺rowVersion返回统一错误体() throws Exception {
        mockMvc.perform(put("/api/v1/mappings/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_ORDER_MAPPING\",\"name\":\"付款单映射\",\"effectiveFrom\":\"2026-01-01\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.rowVersion").isString());
    }

    @Test
    void 删除映射定义返回204() throws Exception {
        mockMvc.perform(delete("/api/v1/mappings/1"))
                .andExpect(status().isNoContent());
        verify(mappingDefService).delete(1L);
    }

    @Test
    void 映射定义不存在返回404统一错误体() throws Exception {
        when(mappingDefService.get(999L))
                .thenThrow(BizException.notFound("RULE_MAPPING_NOT_FOUND", "映射定义不存在：id=999"));

        mockMvc.perform(get("/api/v1/mappings/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RULE_MAPPING_NOT_FOUND"));
    }

    @Test
    void 查询映射行列表返回数组结构() throws Exception {
        var item = new MappingItemResponse(10L, 1L, "amount", "SOURCE", "pay_amount", null, null,
                null, null, 10, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(mappingDefService.listItems(1L)).thenReturn(List.of(item));

        mockMvc.perform(get("/api/v1/mappings/1/items"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].targetField").value("amount"))
                .andExpect(jsonPath("$[0].valueMethod").value("SOURCE"))
                .andExpect(jsonPath("$[0].sourceField").value("pay_amount"))
                .andExpect(jsonPath("$[0].displayOrder").value(10))
                .andExpect(jsonPath("$[0].rowVersion").value(0));
    }

    @Test
    void 新增映射行返回201() throws Exception {
        var item = new MappingItemResponse(10L, 1L, "amount", "SOURCE", "pay_amount", null, null,
                null, null, 10, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(mappingDefService.addItem(eq(1L), any())).thenReturn(item);

        mockMvc.perform(post("/api/v1/mappings/1/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetField\":\"amount\",\"valueMethod\":\"SOURCE\",\"sourceField\":\"pay_amount\",\"displayOrder\":10}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.targetField").value("amount"))
                .andExpect(jsonPath("$.valueMethod").value("SOURCE"));
    }

    @Test
    void 新增映射行缺valueMethod返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/mappings/1/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetField\":\"amount\",\"sourceField\":\"pay_amount\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.valueMethod").isString());
    }

    @Test
    void 新增映射行取值方式非法返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/mappings/1/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetField\":\"amount\",\"valueMethod\":\"SCRIPT\",\"sourceField\":\"pay_amount\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.valueMethod").isString());
    }

    @Test
    void 更新映射行缺rowVersion返回统一错误体() throws Exception {
        mockMvc.perform(put("/api/v1/mappings/1/items/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetField\":\"amount\",\"valueMethod\":\"SOURCE\",\"sourceField\":\"pay_amount\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.rowVersion").isString());
    }

    @Test
    void 删除映射行返回204() throws Exception {
        mockMvc.perform(delete("/api/v1/mappings/1/items/10"))
                .andExpect(status().isNoContent());
        verify(mappingDefService).deleteItem(1L, 10L);
    }

    @Test
    void 校验端点返回命中明细结构() throws Exception {
        var errors = List.of(new MappingValidationError(null, "amount", "SOURCE_FIELD_REQUIRED",
                "取值方式 SOURCE 需要来源字段 sourceField"));
        when(mappingDefService.validate(1L)).thenReturn(new MappingValidationResponse(false, errors));

        mockMvc.perform(post("/api/v1/mappings/1/validate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errors[0].itemId").isEmpty())
                .andExpect(jsonPath("$.errors[0].targetField").value("amount"))
                .andExpect(jsonPath("$.errors[0].rule").value("SOURCE_FIELD_REQUIRED"))
                .andExpect(jsonPath("$.errors[0].message").isString());
    }

    @Test
    void 新增映射行来源缺失返回422统一错误体() throws Exception {
        when(mappingDefService.addItem(eq(1L), any()))
                .thenThrow(BizException.unprocessable("RULE_MAPPING_ITEM_INVALID", "映射行校验失败",
                        Map.of("errors", List.of(new MappingValidationError(null, "amount",
                                "SOURCE_FIELD_REQUIRED", "取值方式 SOURCE 需要来源字段 sourceField")))));

        mockMvc.perform(post("/api/v1/mappings/1/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetField\":\"amount\",\"valueMethod\":\"SOURCE\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("RULE_MAPPING_ITEM_INVALID"))
                .andExpect(jsonPath("$.message").value("映射行校验失败"))
                .andExpect(jsonPath("$.details.errors[0].targetField").value("amount"))
                .andExpect(jsonPath("$.details.errors[0].rule").value("SOURCE_FIELD_REQUIRED"))
                .andExpect(jsonPath("$.details.errors[0].message").isString());
    }
}
