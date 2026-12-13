package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.service.FilterGroupService;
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
 * 条件组端点契约测试（P2-05）：头分页/创建/更新/删除 + 条件叶子子资源 + 字段白名单端点、请求体校验、统一错误体。
 */
@WebMvcTest(controllers = FilterGroupController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class FilterGroupControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private FilterGroupService filterGroupService;

    @Test
    void 分页响应包裹totalPagePageSizeList() throws Exception {
        var item = new FilterGroupResponse(1L, "PAY_ORDER_FILTER", "付款单筛选", "AND", null, "DRAFT",
                LocalDate.of(2026, 1, 1), null, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(filterGroupService.page(isNull(), isNull(), isNull(), isNull(), any()))
                .thenReturn(new PageResponse<>(57, 1, 20, List.of(item)));

        mockMvc.perform(get("/api/v1/filter-groups"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(57))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].code").value("PAY_ORDER_FILTER"))
                .andExpect(jsonPath("$.list[0].logic").value("AND"))
                .andExpect(jsonPath("$.list[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.list[0].rowVersion").value(0));
    }

    @Test
    void 排序参数命中白名单透传service_非法返回400() throws Exception {
        when(filterGroupService.page(any(), any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/filter-groups")
                        .param("sortField", "name").param("sortOrder", "desc"))
                .andExpect(status().isOk());
        verify(filterGroupService).page(isNull(), isNull(), eq("name"), eq("desc"), any());
        mockMvc.perform(get("/api/v1/filter-groups").param("sortField", "code"))
                .andExpect(status().isOk());
        verify(filterGroupService).page(isNull(), isNull(), eq("code"), eq("asc"), any());

        mockMvc.perform(get("/api/v1/filter-groups").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RULE_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/filter-groups").param("sortOrder", "asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RULE_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/filter-groups")
                        .param("sortField", "code").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RULE_SORT_ORDER_INVALID"));
    }

    @Test
    void 创建缺effectiveFrom返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/filter-groups")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_ORDER_FILTER\",\"name\":\"付款单筛选\",\"requestId\":\"req-test-001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.effectiveFrom").isString());
    }

    @Test
    void 创建返回201() throws Exception {
        var created = new FilterGroupResponse(1L, "PAY_ORDER_FILTER", "付款单筛选", "AND", null, "DRAFT",
                LocalDate.of(2026, 1, 1), null, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(filterGroupService.create(any())).thenReturn(created);

        mockMvc.perform(post("/api/v1/filter-groups")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_ORDER_FILTER\",\"name\":\"付款单筛选\",\"effectiveFrom\":\"2026-01-01\",\"requestId\":\"req-test-001\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("PAY_ORDER_FILTER"))
                .andExpect(jsonPath("$.logic").value("AND"))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void 编码冲突返回409统一错误体() throws Exception {
        when(filterGroupService.create(any()))
                .thenThrow(BizException.conflict("RULE_FILTER_GROUP_CODE_DUPLICATED", "条件组编码已存在：PAY_ORDER_FILTER"));

        mockMvc.perform(post("/api/v1/filter-groups")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_ORDER_FILTER\",\"name\":\"付款单筛选\",\"effectiveFrom\":\"2026-01-01\",\"requestId\":\"req-test-001\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RULE_FILTER_GROUP_CODE_DUPLICATED"));
    }

    @Test
    void 更新缺rowVersion返回统一错误体() throws Exception {
        mockMvc.perform(put("/api/v1/filter-groups/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_ORDER_FILTER\",\"name\":\"付款单筛选\",\"logic\":\"AND\",\"effectiveFrom\":\"2026-01-01\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.rowVersion").isString());
    }

    @Test
    void 删除条件组返回204() throws Exception {
        mockMvc.perform(delete("/api/v1/filter-groups/1"))
                .andExpect(status().isNoContent());
        verify(filterGroupService).delete(1L);
    }

    @Test
    void 条件组不存在返回404统一错误体() throws Exception {
        when(filterGroupService.get(999L))
                .thenThrow(BizException.notFound("RULE_FILTER_GROUP_NOT_FOUND", "条件组不存在：id=999"));

        mockMvc.perform(get("/api/v1/filter-groups/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RULE_FILTER_GROUP_NOT_FOUND"));
    }

    @Test
    void 查询条件列表返回数组结构() throws Exception {
        var condition = new FilterConditionResponse(10L, 1L, "amount", "GE", "100.00", 10, 0L,
                OffsetDateTime.now(), OffsetDateTime.now());
        when(filterGroupService.listConditions(1L)).thenReturn(List.of(condition));

        mockMvc.perform(get("/api/v1/filter-groups/1/conditions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fieldName").value("amount"))
                .andExpect(jsonPath("$[0].operator").value("GE"))
                .andExpect(jsonPath("$[0].value").value("100.00"))
                .andExpect(jsonPath("$[0].displayOrder").value(10))
                .andExpect(jsonPath("$[0].rowVersion").value(0));
    }

    @Test
    void 新增条件返回201() throws Exception {
        var condition = new FilterConditionResponse(10L, 1L, "amount", "GE", "100.00", 10, 0L,
                OffsetDateTime.now(), OffsetDateTime.now());
        when(filterGroupService.addCondition(eq(1L), any())).thenReturn(condition);

        mockMvc.perform(post("/api/v1/filter-groups/1/conditions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldName\":\"amount\",\"operator\":\"GE\",\"value\":\"100.00\",\"displayOrder\":10}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fieldName").value("amount"))
                .andExpect(jsonPath("$.operator").value("GE"));
    }

    @Test
    void 新增条件缺operator返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/filter-groups/1/conditions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldName\":\"amount\",\"value\":\"100.00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.operator").isString());
    }

    @Test
    void 新增条件字段不在白名单返回400统一错误体() throws Exception {
        when(filterGroupService.addCondition(eq(1L), any()))
                .thenThrow(BizException.badRequest("RULE_FILTER_FIELD_NOT_ALLOWED", "字段名不在元数据白名单内：evil_col"));

        mockMvc.perform(post("/api/v1/filter-groups/1/conditions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldName\":\"evil_col\",\"operator\":\"EQ\",\"value\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RULE_FILTER_FIELD_NOT_ALLOWED"));
    }

    @Test
    void 更新条件缺rowVersion返回统一错误体() throws Exception {
        mockMvc.perform(put("/api/v1/filter-groups/1/conditions/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldName\":\"amount\",\"operator\":\"GE\",\"value\":\"100.00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.rowVersion").isString());
    }

    @Test
    void 删除条件返回204() throws Exception {
        mockMvc.perform(delete("/api/v1/filter-groups/1/conditions/10"))
                .andExpect(status().isNoContent());
        verify(filterGroupService).deleteCondition(1L, 10L);
    }

    @Test
    void 查询字段白名单返回数组结构() throws Exception {
        var field = new FilterFieldMetaResponse(1L, "amount", "DECIMAL", "金额（本位币）", null, 2);
        when(filterGroupService.listFields()).thenReturn(List.of(field));

        mockMvc.perform(get("/api/v1/filter-fields"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fieldName").value("amount"))
                .andExpect(jsonPath("$[0].fieldType").value("DECIMAL"))
                .andExpect(jsonPath("$[0].description").value("金额（本位币）"));
    }
}
