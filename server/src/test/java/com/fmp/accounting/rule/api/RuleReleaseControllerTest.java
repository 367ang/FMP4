package com.fmp.accounting.rule.api;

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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 规则发布快照端点契约测试（P2-14）：freeze/unfreeze/releases 端点、请求体校验、统一错误体。
 */
@WebMvcTest(controllers = RuleReleaseController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class RuleReleaseControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RuleReleaseService ruleReleaseService;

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
