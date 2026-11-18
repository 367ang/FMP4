package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.ingestion.service.InterfaceReleaseService;
import com.fmp.accounting.ingestion.service.InterfaceTemplateService;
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
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 接口发布与配置模板端点契约测试（P3-07）：发布/解冻/停用/版本历史/模板导出导入、
 * 请求体校验、统一错误体。
 */
@WebMvcTest(controllers = InterfaceReleaseController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class InterfaceReleaseControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private InterfaceReleaseService interfaceReleaseService;

    @MockitoBean
    private InterfaceTemplateService interfaceTemplateService;

    @Test
    void 发布返回版本响应且无请求体时操作人缺省() throws Exception {
        when(interfaceReleaseService.publish(eq(1L), isNull()))
                .thenReturn(new InterfaceVersionResponse(10L, 1L, 1, "{\"code\":\"PAY_ORDER\"}",
                        "hash64", "system", OffsetDateTime.now()));

        mockMvc.perform(post("/api/v1/interfaces/1/publish"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interfaceId").value(1))
                .andExpect(jsonPath("$.versionNo").value(1))
                .andExpect(jsonPath("$.operator").value("system"));
    }

    @Test
    void 发布携带操作人且校验失败返回422完整明细() throws Exception {
        when(interfaceReleaseService.publish(eq(1L), eq("tester")))
                .thenThrow(BizException.unprocessable("ING_INTERFACE_VALIDATE_FAILED",
                        "发布前完整性校验未通过",
                        Map.of("errors", List.of(Map.of(
                                "fieldCode", "", "rule", "UNIQUE_KEY_REQUIRED",
                                "message", "接口须至少配置 1 个参与业务唯一键的字段（组合 source_record_key 的前提）")))));

        mockMvc.perform(post("/api/v1/interfaces/1/publish")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"operator":"tester"}"""))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_INTERFACE_VALIDATE_FAILED"))
                .andExpect(jsonPath("$.details.errors[0].rule").value("UNIQUE_KEY_REQUIRED"));
    }

    @Test
    void 重复发布返回409统一错误体() throws Exception {
        when(interfaceReleaseService.publish(eq(1L), any()))
                .thenThrow(BizException.conflict("ING_INTERFACE_ALREADY_PUBLISHED", "接口已发布"));

        mockMvc.perform(post("/api/v1/interfaces/1/publish"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ING_INTERFACE_ALREADY_PUBLISHED"));
    }

    @Test
    void 解冻与停用返回204() throws Exception {
        mockMvc.perform(post("/api/v1/interfaces/1/unfreeze"))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/api/v1/interfaces/1/disable"))
                .andExpect(status().isNoContent());
        verify(interfaceReleaseService).unfreeze(1L);
        verify(interfaceReleaseService).disable(1L);
    }

    @Test
    void 版本历史返回倒序数组结构() throws Exception {
        var version = new InterfaceVersionResponse(10L, 1L, 2, "{\"code\":\"PAY_ORDER\"}",
                "hash64", "system", OffsetDateTime.now());
        when(interfaceReleaseService.listVersions(1L)).thenReturn(List.of(version));

        mockMvc.perform(get("/api/v1/interfaces/1/versions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].versionNo").value(2))
                .andExpect(jsonPath("$[0].contentHash").value("hash64"));
    }

    @Test
    void 模板导出返回templateVersionInterfaceContentHash() throws Exception {
        when(interfaceTemplateService.export(1L))
                .thenReturn(new InterfaceTemplateResponse(1,
                        new InterfaceTemplateInterface("PAY_ORDER", "付款单接口", null, List.of()),
                        "hash64"));

        mockMvc.perform(get("/api/v1/interfaces/1/template"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.templateVersion").value(1))
                .andExpect(jsonPath("$.interface.code").value("PAY_ORDER"))
                .andExpect(jsonPath("$.contentHash").value("hash64"));
    }

    @Test
    void 模板导入返回201新草稿() throws Exception {
        var created = new InterfaceDefResponse(2L, "NEW_CODE", "新接口", null, "DRAFT",
                0L, OffsetDateTime.now(), OffsetDateTime.now());
        when(interfaceTemplateService.importTemplate(any())).thenReturn(created);

        mockMvc.perform(post("/api/v1/interfaces/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"templateVersion":1,
                                 "interface":{"code":"NEW_CODE","name":"新接口","fields":[]},
                                 "contentHash":"hash64"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("NEW_CODE"))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void 模板导入哈希不一致返回422统一错误体() throws Exception {
        when(interfaceTemplateService.importTemplate(any()))
                .thenThrow(BizException.unprocessable("ING_TEMPLATE_HASH_MISMATCH",
                        "模板内容哈希校验失败，内容可能被篡改，拒绝导入",
                        Map.of("errors", List.of(Map.of("rule", "TEMPLATE_HASH_MISMATCH",
                                "message", "contentHash 与 interface 内容重算值不一致")))));

        mockMvc.perform(post("/api/v1/interfaces/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"templateVersion":1,
                                 "interface":{"code":"NEW_CODE","name":"新接口","fields":[]},
                                 "contentHash":"tampered"}"""))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_TEMPLATE_HASH_MISMATCH"))
                .andExpect(jsonPath("$.details.errors[0].rule").value("TEMPLATE_HASH_MISMATCH"));
    }

    @Test
    void 模板导入缺templateVersion返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/interfaces/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"interface":{"code":"NEW_CODE","name":"新接口"},"contentHash":"hash64"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.templateVersion").isString());
    }
}
