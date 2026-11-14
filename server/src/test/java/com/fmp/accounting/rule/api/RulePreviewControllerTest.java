package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.service.ConfigPreviewService;
import com.fmp.accounting.rule.service.ConfigValidateService;
import com.fmp.accounting.rule.service.RuleReleaseService;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 样本预览端点契约测试（P2-17）：POST /api/v1/releases/preview。
 */
@WebMvcTest(controllers = RuleReleaseController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class RulePreviewControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RuleReleaseService ruleReleaseService;

    @MockitoBean
    private ConfigValidateService configValidateService;

    @MockitoBean
    private ConfigPreviewService configPreviewService;

    @Test
    void 条件组预览返回200与命中路径逐条件明细结构() throws Exception {
        when(configPreviewService.preview("filter_group", 1L, Map.of("amount", "150.00")))
                .thenReturn(PreviewResponse.forFilterGroup(true,
                        "condition[field=amount][GE] 命中",
                        List.of(new FilterConditionPreview("condition[field=amount][GE] 命中",
                                "amount", "GE", "100.00", true))));

        mockMvc.perform(post("/api/v1/releases/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"configType":"filter_group","configId":1,"sample":{"amount":"150.00"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(true))
                .andExpect(jsonPath("$.path").value("condition[field=amount][GE] 命中"))
                .andExpect(jsonPath("$.details[0].fieldName").value("amount"))
                .andExpect(jsonPath("$.details[0].operator").value("GE"))
                .andExpect(jsonPath("$.details[0].hit").value(true))
                .andExpect(jsonPath("$.targetFields").value(nullValue()))
                .andExpect(jsonPath("$.errors").value(nullValue()));
    }

    @Test
    void 映射预览返回200与目标字段错误明细结构() throws Exception {
        when(configPreviewService.preview("mapping_def", 2L, Map.of("direction", "DR")))
                .thenReturn(PreviewResponse.forMappingDef(
                        Map.of("direction", "借方"),
                        List.of()));

        mockMvc.perform(post("/api/v1/releases/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"configType":"mapping_def","configId":2,"sample":{"direction":"DR"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetFields.direction").value("借方"))
                .andExpect(jsonPath("$.errors").isEmpty())
                .andExpect(jsonPath("$.matched").value(nullValue()))
                .andExpect(jsonPath("$.details").value(nullValue()));
    }

    @Test
    void 缺configId返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/releases/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configType\":\"filter_group\",\"sample\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.configId").isString());
    }

    @Test
    void 缺sample返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/releases/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configType\":\"filter_group\",\"configId\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.sample").isString());
    }
}
