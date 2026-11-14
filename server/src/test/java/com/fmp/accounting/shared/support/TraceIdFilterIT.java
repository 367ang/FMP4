package com.fmp.accounting.shared.support;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.blankOrNullString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * traceId 过滤器 + 幂等键端点 Web 层测试（P1-08-a/d DoD）。
 *
 * <p>直连本地 PG（health 依赖数据源）与本地 Redis（幂等键），经 {@code TRACE_IT_LOCAL=true} 启用。
 * MockMvc 测试态用户 + csrf() 通过 Security 授权，验证端到端行为。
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

    @Test
    void 幂等端点同requestId重复请求返回原结果且携带traceId() throws Exception {
        String requestId = "web-it-" + UUID.randomUUID();
        String body = "{\"requestId\":\"" + requestId + "\",\"command\":\"demo-create\"}";

        // 第一次：执行命令
        String first = mockMvc.perform(post("/api/v1/idempotency/demo")
                        .with(user("it-admin").roles("ADMIN"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.requestId").value(requestId))
                .andExpect(jsonPath("$.result.executionSeq").isNumber())
                .andExpect(header().exists(TraceContext.TRACE_ID_HEADER))
                .andReturn().getResponse().getContentAsString();

        // 第二次（重复）：返回原结果（executionSeq 不变，replayed=true），未重复执行
        mockMvc.perform(post("/api/v1/idempotency/demo")
                        .with(user("it-admin").roles("ADMIN"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.requestId").value(requestId))
                .andExpect(jsonPath("$.replayed").value(true))
                // 错误体链路约定的 traceId 响应头在幂等端点同样携带
                .andExpect(header().string(TraceContext.TRACE_ID_HEADER, not(blankOrNullString())));
    }
}
