package com.fmp.accounting.masterdata.api;

import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.masterdata.service.ValueSetService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.junit.jupiter.api.Test;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 值集端点契约测试（P1-04-a + P2-08）：分页响应包裹、统一错误体、参数校验、引用/停用/删除。
 */
// 排除 MyBatis 自动配置：切片测试无 SqlSessionFactory，避免全包 Mapper 扫描导致 BeanCreationException；
// 契约测试关注分页/错误体，关闭安全过滤器（认证授权由 AuthAndAuthorizationTest 专门覆盖）
@WebMvcTest(controllers = ValueSetController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class ValueSetControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ValueSetService valueSetService;

    @Test
    void 分页响应包裹totalPagePageSizeList() throws Exception {
        var item = new ValueSetResponse(1L, "PAY_DIRECTION", "收付方向", null, "FREE",
                null, null, 0, OffsetDateTime.now(), OffsetDateTime.now());
        when(valueSetService.page(isNull(), isNull(), isNull(), any()))
                .thenReturn(new PageResponse<>(57, 1, 20, List.of(item)));

        mockMvc.perform(get("/api/v1/value-sets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(57))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].code").value("PAY_DIRECTION"))
                .andExpect(jsonPath("$.list[0].version").value(0));
    }

    // ===== 列表排序契约（ADR-0010）=====

    @Test
    void 排序参数命中白名单透传service_仅sortField默认升序() throws Exception {
        when(valueSetService.page(any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/value-sets")
                        .param("sortField", "name").param("sortOrder", "desc"))
                .andExpect(status().isOk());
        verify(valueSetService).page(isNull(), eq("name"), eq("desc"), any());

        mockMvc.perform(get("/api/v1/value-sets").param("sortField", "code"))
                .andExpect(status().isOk());
        verify(valueSetService).page(isNull(), eq("code"), eq("asc"), any());
    }

    @Test
    void 非法sortField返回400统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/value-sets").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MD_SORT_FIELD_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 仅sortOrder缺失sortField返回400() throws Exception {
        mockMvc.perform(get("/api/v1/value-sets").param("sortOrder", "asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MD_SORT_FIELD_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 非法sortOrder返回400统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/value-sets")
                        .param("sortField", "code").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MD_SORT_ORDER_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 排序白名单与OpenAPI枚举一致() throws Exception {
        // 契约兜底：@Schema(allowableValues) 枚举与运行时白名单（ListSortSupport）一致
        var method = ValueSetController.class.getMethod("page",
                String.class, String.class, String.class, PageRequest.class);
        var allowableValues = new ArrayList<List<String>>();
        for (var p : method.getParameters()) {
            var param = p.getAnnotation(io.swagger.v3.oas.annotations.Parameter.class);
            if (param != null && param.schema() != null
                    && param.schema().allowableValues() != null && param.schema().allowableValues().length > 0) {
                allowableValues.add(List.of(param.schema().allowableValues()));
            }
        }
        assertThat(allowableValues).contains(
                ValueSetController.VALUE_SET_SORT_FIELDS,
                List.of("asc", "desc"));
    }

    @Test
    void 分页参数越界返回统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/value-sets?page=0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.details.fields.page").isString());
    }

    @Test
    void 创建缺requestId返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/value-sets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_DIRECTION\",\"name\":\"收付方向\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.requestId").isString());
    }

    @Test
    void 业务冲突返回409统一错误体() throws Exception {
        when(valueSetService.create(any()))
                .thenThrow(BizException.conflict("MD_VALUE_SET_CODE_DUPLICATED", "值集编码已存在：PAY_DIRECTION"));

        mockMvc.perform(post("/api/v1/value-sets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PAY_DIRECTION\",\"name\":\"收付方向\",\"requestId\":\"req-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MD_VALUE_SET_CODE_DUPLICATED"))
                .andExpect(jsonPath("$.message").value("值集编码已存在：PAY_DIRECTION"));
    }

    // ===== P2-08 引用查询 / 停用 / 删除 =====

    @Test
    void 引用查询返回空列表() throws Exception {
        when(valueSetService.listReferences(1L)).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/value-sets/1/references"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void 停用缺version返回统一错误体() throws Exception {
        mockMvc.perform(put("/api/v1/value-sets/1/disable")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.version").isString());
    }

    @Test
    void 停用成功返回更新后值集() throws Exception {
        var updated = new ValueSetResponse(1L, "PAY_DIRECTION", "收付方向", null, "FREE",
                null, java.time.LocalDate.of(2026, 11, 14), 1,
                OffsetDateTime.now(), OffsetDateTime.now());
        when(valueSetService.disable(eq(1L), any()))
                .thenReturn(updated);

        mockMvc.perform(put("/api/v1/value-sets/1/disable")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveTo").value("2026-11-14"))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void 停用已停用值集返回409() throws Exception {
        when(valueSetService.disable(eq(1L), any()))
                .thenThrow(BizException.conflict("MD_VALUE_SET_ALREADY_DISABLED", "值集已停用，不可重复停用：id=1"));

        mockMvc.perform(put("/api/v1/value-sets/1/disable")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MD_VALUE_SET_ALREADY_DISABLED"));
    }

    @Test
    void 删除无引用值集返回204() throws Exception {
        doNothing().when(valueSetService).delete(1L);

        mockMvc.perform(delete("/api/v1/value-sets/1"))
                .andExpect(status().isNoContent());
    }

    @Test
    void 删除被引用值集返回409() throws Exception {
        doThrow(BizException.conflict("MD_VALUE_SET_REFERENCED", "值集已被引用，不可删除：id=1"))
                .when(valueSetService).delete(1L);

        mockMvc.perform(delete("/api/v1/value-sets/1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MD_VALUE_SET_REFERENCED"));
    }
}
