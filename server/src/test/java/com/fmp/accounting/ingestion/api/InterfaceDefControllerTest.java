package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.ingestion.service.InterfaceDefService;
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
 * 接口定义端点契约测试（P3-05）：头分页/创建/更新/删除 + 字段行子资源、请求体校验、统一错误体。
 */
@WebMvcTest(controllers = InterfaceDefController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class InterfaceDefControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private InterfaceDefService interfaceDefService;

    @Test
    void 分页响应包裹totalPagePageSizeList() throws Exception {
        var item = new InterfaceDefResponse(1L, "PAY_ORDER", "付款单接口", null, "DRAFT",
                0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(interfaceDefService.page(any(), any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(57, 1, 20, List.of(item)));

        mockMvc.perform(get("/api/v1/interfaces"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(57))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].code").value("PAY_ORDER"))
                .andExpect(jsonPath("$.list[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.list[0].rowVersion").value(0));
    }

    @Test
    void 排序参数命中白名单透传service_非法返回400() throws Exception {
        when(interfaceDefService.page(any(), any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/interfaces")
                        .param("sortField", "name").param("sortOrder", "desc"))
                .andExpect(status().isOk());
        verify(interfaceDefService).page(isNull(), isNull(), eq("name"), eq("desc"), any());
        mockMvc.perform(get("/api/v1/interfaces").param("sortField", "code"))
                .andExpect(status().isOk());
        verify(interfaceDefService).page(isNull(), isNull(), eq("code"), eq("asc"), any());

        mockMvc.perform(get("/api/v1/interfaces").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/interfaces").param("sortOrder", "asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/interfaces")
                        .param("sortField", "code").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_ORDER_INVALID"));
    }

    @Test
    void 创建缺requestId返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/interfaces")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"PAY_ORDER","name":"付款单接口"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.requestId").isString());
    }

    @Test
    void 创建返回201() throws Exception {
        var created = new InterfaceDefResponse(1L, "PAY_ORDER", "付款单接口", null, "DRAFT",
                0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(interfaceDefService.create(any())).thenReturn(created);

        mockMvc.perform(post("/api/v1/interfaces")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"PAY_ORDER","name":"付款单接口","requestId":"req-test-001"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("PAY_ORDER"))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void 编码冲突返回409统一错误体() throws Exception {
        when(interfaceDefService.create(any()))
                .thenThrow(BizException.conflict("ING_INTERFACE_CODE_DUPLICATED", "接口编码已存在：PAY_ORDER"));

        mockMvc.perform(post("/api/v1/interfaces")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"PAY_ORDER","name":"付款单接口","requestId":"req-test-001"}"""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ING_INTERFACE_CODE_DUPLICATED"));
    }

    @Test
    void 更新缺rowVersion返回统一错误体() throws Exception {
        mockMvc.perform(put("/api/v1/interfaces/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"PAY_ORDER","name":"付款单接口"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.rowVersion").isString());
    }

    @Test
    void 接口不存在返回404统一错误体() throws Exception {
        when(interfaceDefService.get(999L))
                .thenThrow(BizException.notFound("ING_INTERFACE_NOT_FOUND", "接口不存在：id=999"));

        mockMvc.perform(get("/api/v1/interfaces/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ING_INTERFACE_NOT_FOUND"));
    }

    @Test
    void 删除接口返回204() throws Exception {
        mockMvc.perform(delete("/api/v1/interfaces/1"))
                .andExpect(status().isNoContent());
        verify(interfaceDefService).delete(1L);
    }

    @Test
    void 查询字段行列表返回数组结构() throws Exception {
        var field = new InterfaceFieldDefResponse(10L, 1L, "bizNo", "业务单号", "LINE", "CHAR",
                true, 64, null, null, true, 1, 10, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(interfaceDefService.listFields(1L)).thenReturn(List.of(field));

        mockMvc.perform(get("/api/v1/interfaces/1/fields"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fieldCode").value("bizNo"))
                .andExpect(jsonPath("$[0].scope").value("LINE"))
                .andExpect(jsonPath("$[0].fieldType").value("CHAR"))
                .andExpect(jsonPath("$[0].uniqueKeyFlag").value(true))
                .andExpect(jsonPath("$[0].uniqueKeyOrder").value(1))
                .andExpect(jsonPath("$[0].rowVersion").value(0));
    }

    @Test
    void 新增字段行返回201() throws Exception {
        var field = new InterfaceFieldDefResponse(10L, 1L, "bizNo", "业务单号", "LINE", "CHAR",
                true, 64, null, null, true, 1, 10, 0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(interfaceDefService.addField(eq(1L), any())).thenReturn(field);

        mockMvc.perform(post("/api/v1/interfaces/1/fields")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fieldCode":"bizNo","fieldName":"业务单号","scope":"LINE","fieldType":"CHAR",
                                "length":64,"uniqueKeyFlag":true,"uniqueKeyOrder":1,"requestId":"req-test-002"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fieldCode").value("bizNo"))
                .andExpect(jsonPath("$.uniqueKeyOrder").value(1));
    }

    @Test
    void 新增字段行缺scope返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/interfaces/1/fields")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fieldCode":"bizNo","fieldName":"业务单号","fieldType":"CHAR","requestId":"req-test-002"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.scope").isString());
    }

    @Test
    void 非法字段类型返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/interfaces/1/fields")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fieldCode":"amount","fieldName":"金额","scope":"LINE","fieldType":"TEXT","requestId":"req-test-002"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.fieldType").isString());
    }

    @Test
    void 更新字段行缺rowVersion返回统一错误体() throws Exception {
        mockMvc.perform(put("/api/v1/interfaces/1/fields/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fieldCode":"bizNo","fieldName":"业务单号","scope":"LINE","fieldType":"CHAR"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.rowVersion").isString());
    }

    @Test
    void 删除字段行返回204() throws Exception {
        mockMvc.perform(delete("/api/v1/interfaces/1/fields/10"))
                .andExpect(status().isNoContent());
        verify(interfaceDefService).deleteField(1L, 10L);
    }

    @Test
    void 字段行校验失败返回422统一错误体与完整明细() throws Exception {
        when(interfaceDefService.addField(eq(1L), any()))
                .thenThrow(BizException.unprocessable("ING_INTERFACE_FIELD_INVALID",
                        "接口字段行校验失败",
                        Map.of("errors", List.of(Map.of(
                                "fieldCode", "amount",
                                "rule", "UNIQUE_KEY_ORDER_REQUIRED",
                                "message", "参与业务唯一键的字段须配置序号 uniqueKeyOrder（1 起）")))));

        mockMvc.perform(post("/api/v1/interfaces/1/fields")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fieldCode":"amount","fieldName":"金额","scope":"LINE","fieldType":"DECIMAL",
                                "precision":2,"uniqueKeyFlag":true,"requestId":"req-test-002"}"""))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_INTERFACE_FIELD_INVALID"))
                .andExpect(jsonPath("$.details.errors[0].fieldCode").value("amount"))
                .andExpect(jsonPath("$.details.errors[0].rule").value("UNIQUE_KEY_ORDER_REQUIRED"));
    }
}
