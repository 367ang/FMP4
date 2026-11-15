package com.fmp.accounting.shared.support;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * traceId 过滤器 Web 层测试（P1-08-a DoD）。
 *
 * <p>直连本地 PG（health 依赖数据源），经 {@code TRACE_IT_LOCAL=true} 启用。
 * 验证 traceId 生成/透传与 Actuator 指标端点暴露。
 */
@SpringBootTest
@AutoConfigureMockMvc
// 测试上下文默认禁用指标导出（DisableObservabilityContextCustomizer），prometheus 端点不会注册；
// 显式启用以验证 Actuator 指标端点暴露（P1-08-a DoD）
@AutoConfigureObservability
@org.junit.jupiter.api.Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.shared.support.TraceIdFilterIT#isLocalEnabled",
        disabledReason = "未设置 TRACE_IT_LOCAL=true，跳过本地 Web 集成测试")
class TraceIdFilterIT {

    static boolean isLocalEnabled() {
        return "true".equalsIgnoreCase(System.getenv("TRACE_IT_LOCAL"));
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void 无traceId头时生成并回写响应头() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().exists(TraceContext.TRACE_ID_HEADER));
    }

    @Test
    void 携带traceId头时透传() throws Exception {
        mockMvc.perform(get("/actuator/health")
                        .header(TraceContext.TRACE_ID_HEADER, "trace-passthrough-001"))
                .andExpect(status().isOk())
                .andExpect(header().string(TraceContext.TRACE_ID_HEADER, "trace-passthrough-001"));
    }

    @Test
    void prometheus端点暴露() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk());
    }
}
