package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.service.ConfigPreviewService;
import com.fmp.accounting.rule.service.ConfigValidateService;
import com.fmp.accounting.rule.service.RuleReleaseService;
import com.fmp.accounting.shared.api.BizException;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 规则发布快照端点契约测试（P2-14；P2-16 增加 /validate 与 freeze 422 结构）。
 */
@WebMvcTest(controllers = RuleReleaseController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class RuleReleaseControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RuleReleaseService ruleReleaseService;

    @MockitoBean
    private ConfigValidateService configValidateService;

    @MockitoBean
    private ConfigPreviewService configPreviewService;

    @Test
    void 冻结返回201与快照结构() throws Exception {
        when(ruleReleaseService.freeze(eq("filter_group"), eq(1L), any()))
                .thenReturn(releaseResponse(10L, 1));

        mockMvc.perform(post("/api/v1/releases/freeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configType\":\"filter_group\",\"configId\":1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.releaseId").value(10))
                .andExpect(jsonPath("$.configType").value("filter_group"))
                .andExpect(jsonPath("$.configId").value(1))
                .andExpect(jsonPath("$.versionNo").value(1))
                .andExpect(jsonPath("$.contentHash").value("a".repeat(64)));
    }

    @Test
    void 冻结缺configId返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/releases/freeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configType\":\"filter_group\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.configId").isString());
    }

    @Test
    void 冻结非法configType返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/releases/freeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configType\":\"subject\",\"configId\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.configType").isString());
    }

    @Test
    void 校验通过返回200与valid结构() throws Exception {
        when(configValidateService.validate("filter_group", 1L))
                .thenReturn(new ConfigValidationResponse(true, List.of()));

        mockMvc.perform(post("/api/v1/releases/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configType\":\"filter_group\",\"configId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.errors").isEmpty());
    }

    @Test
    void 校验不通过返回200与错误明细结构() throws Exception {
        when(configValidateService.validate("filter_group", 1L))
                .thenReturn(new ConfigValidationResponse(false, List.of(
                        new ConfigValidationError("filter_condition[0].fieldName",
                                "RULE_VALIDATE_FIELD_NOT_ALLOWED", "字段名不在元数据白名单内：x"))));

        mockMvc.perform(post("/api/v1/releases/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configType\":\"filter_group\",\"configId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errors[0].path").value("filter_condition[0].fieldName"))
                .andExpect(jsonPath("$.errors[0].rule").value("RULE_VALIDATE_FIELD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.errors[0].message").isString());
    }

    @Test
    void 冻结前校验不通过返回422统一错误体() throws Exception {
        when(ruleReleaseService.freeze(eq("filter_group"), eq(1L), any()))
                .thenThrow(BizException.unprocessable("RULE_VALIDATE_FAILED", "冻结前完整性校验未通过",
                        Map.of("errors", List.of(new ConfigValidationError("filter_group",
                                "RULE_VALIDATE_EMPTY", "条件组无子组/条件，请先完善配置：id=1")))));

        mockMvc.perform(post("/api/v1/releases/freeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configType\":\"filter_group\",\"configId\":1}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("RULE_VALIDATE_FAILED"))
                .andExpect(jsonPath("$.message").value("冻结前完整性校验未通过"))
                .andExpect(jsonPath("$.details.errors[0].path").value("filter_group"))
                .andExpect(jsonPath("$.details.errors[0].rule").value("RULE_VALIDATE_EMPTY"))
                .andExpect(jsonPath("$.details.errors[0].message").isString());
    }

    @Test
    void 重复冻结返回409统一错误体() throws Exception {
        when(ruleReleaseService.freeze(eq("filter_group"), eq(1L), any()))
                .thenThrow(BizException.conflict("RULE_RELEASE_ALREADY_FROZEN", "条件组已冻结，请勿重复冻结：id=1"));

        mockMvc.perform(post("/api/v1/releases/freeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configType\":\"filter_group\",\"configId\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RULE_RELEASE_ALREADY_FROZEN"));
    }

    @Test
    void 解冻返回204() throws Exception {
        mockMvc.perform(post("/api/v1/releases/unfreeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configType\":\"filter_group\",\"configId\":1}"))
                .andExpect(status().isNoContent());
        verify(ruleReleaseService).unfreeze("filter_group", 1L, null);
    }

    @Test
    void 查询快照列表返回数组并按版本号倒序() throws Exception {
        when(ruleReleaseService.listReleases("filter_group", 1L))
                .thenReturn(List.of(releaseResponse(20L, 2), releaseResponse(10L, 1)));

        mockMvc.perform(get("/api/v1/releases")
                        .param("configType", "filter_group")
                        .param("configId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].versionNo").value(2))
                .andExpect(jsonPath("$[1].versionNo").value(1))
                .andExpect(jsonPath("$[1].releaseId").value(10));
    }

    private static ReleaseResponse releaseResponse(long releaseId, int versionNo) {
        return new ReleaseResponse(releaseId, "filter_group", 1L, versionNo,
                "{\"code\":\"FG1\",\"conditions\":[]}",
                "a".repeat(64),
                "{\"fields\":[]}",
                LocalDate.of(2026, 1, 1), null, "system", OffsetDateTime.now());
    }
}
