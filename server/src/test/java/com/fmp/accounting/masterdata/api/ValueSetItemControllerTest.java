package com.fmp.accounting.masterdata.api;

import com.fmp.accounting.masterdata.service.ValueSetService;
import com.fmp.accounting.shared.api.BizException;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 值项端点契约测试（P2-03）：子资源路径、请求体校验、统一错误体。
 * 与 {@link ValueSetControllerTest} 分离，避免互相影响；复用同一 {@link ValueSetController}。
 */
@WebMvcTest(controllers = ValueSetController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class ValueSetItemControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ValueSetService valueSetService;

    @Test
    void 查询值项列表返回数组结构() throws Exception {
        var item = new ValueSetItemResponse(10L, 1L, "PAY", "支付", 1, true,
                null, null, 0, OffsetDateTime.now(), OffsetDateTime.now());
        when(valueSetService.listItems(1L)).thenReturn(List.of(item));

        mockMvc.perform(get("/api/v1/value-sets/1/items"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].itemCode").value("PAY"))
                .andExpect(jsonPath("$[0].enabled").value(true))
                .andExpect(jsonPath("$[0].version").value(0));
    }

    @Test
    void 新增值项返回201() throws Exception {
        var item = new ValueSetItemResponse(10L, 1L, "PAY", "支付", 0, true,
                null, null, 0, OffsetDateTime.now(), OffsetDateTime.now());
        when(valueSetService.addItem(eq(1L), any())).thenReturn(item);

        mockMvc.perform(post("/api/v1/value-sets/1/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemCode\":\"PAY\",\"itemLabel\":\"支付\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.itemCode").value("PAY"));
    }

    @Test
    void 新增值项缺itemCode返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/value-sets/1/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemLabel\":\"支付\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.itemCode").isString());
    }

    @Test
    void 更新值项校验version必填() throws Exception {
        mockMvc.perform(put("/api/v1/value-sets/1/items/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemCode\":\"PAY\",\"itemLabel\":\"支付\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.version").isString());
    }

    @Test
    void 更新值项返回200() throws Exception {
        var item = new ValueSetItemResponse(10L, 1L, "PAY", "支付渠道", 1, true,
                null, null, 1, OffsetDateTime.now(), OffsetDateTime.now());
        when(valueSetService.updateItem(eq(1L), eq(10L), any())).thenReturn(item);

        mockMvc.perform(put("/api/v1/value-sets/1/items/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemCode\":\"PAY\",\"itemLabel\":\"支付渠道\",\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemLabel").value("支付渠道"))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void 删除值项返回204() throws Exception {
        mockMvc.perform(delete("/api/v1/value-sets/1/items/10"))
                .andExpect(status().isNoContent());
        verify(valueSetService).deleteItem(1L, 10L);
    }

    @Test
    void 值集不存在返回404统一错误体() throws Exception {
        when(valueSetService.listItems(999L))
                .thenThrow(BizException.notFound("MD_VALUE_SET_NOT_FOUND", "值集不存在：id=999"));

        mockMvc.perform(get("/api/v1/value-sets/999/items"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MD_VALUE_SET_NOT_FOUND"));
    }
}
