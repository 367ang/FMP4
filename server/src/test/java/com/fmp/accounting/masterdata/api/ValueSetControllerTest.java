package com.fmp.accounting.masterdata.api;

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
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 值集端点契约测试（P1-04-a）：分页响应包裹、统一错误体、参数校验。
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
        when(valueSetService.page(isNull(), any()))
                .thenReturn(new PageResponse<>(57, 1, 20, List.of(item)));

        mockMvc.perform(get("/api/v1/value-sets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(57))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].code").value("PAY_DIRECTION"))
                .andExpect(jsonPath("$.list[0].version").value(0));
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
}
