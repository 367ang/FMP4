package com.fmp.accounting.audit.service;

import com.fmp.accounting.audit.domain.AuditAction;
import com.fmp.accounting.audit.domain.AuditLog;
import com.fmp.accounting.audit.infra.AuditLogMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 审计留痕集成测试（P1-06-b DoD：集成测试证明操作留痕可查）。
 *
 * <p>运行模式（按优先级）：
 * <ul>
 *   <li>本地 PG 模式：设置环境变量 {@code AUDIT_IT_LOCAL_PG=true} 且本地
 *       {@code jdbc:postgresql://localhost:5432/fmp_dev} 可连（用户 postgres、trust），
 *       直接使用本地库（V2 已迁移）。</li>
 *   <li>Docker 模式：默认。Testcontainers 启动 PostgreSQL 16，容器内自动跑 V2。</li>
 *   <li>两者皆不可用：整个测试类被 {@link EnabledIf} 跳过。</li>
 * </ul>
 *
 * <p>数据隔离：每个用例使用 UUID 生成唯一 objectId/requestId，多次执行互不影响。
 *
 * <p>Flyway 说明：测试禁用 {@code spring.flyway.enabled}，迁移正确性由
 * psql 直跑 V2__audit_log.sql 验证（幂等性），CI 由完整 {@code mvn verify} 走 Flyway 兜底。
 */
@SpringBootTest
@EnabledIf(value = "com.fmp.accounting.audit.service.AuditIntegrationTest#isAvailable",
        disabledReason = "本机无 Docker 且未启用 AUDIT_IT_LOCAL_PG，跳过集成测试")
class AuditIntegrationTest {

    private static PostgreSQLContainer<?> postgres;

    @BeforeAll
    static void startContainer() {
        if (!useLocalPg() && dockerAvailable()) {
            postgres = new PostgreSQLContainer<>("postgres:16-alpine");
            postgres.start();
        }
    }

    @AfterAll
    static void stopContainer() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    static boolean isAvailable() {
        return useLocalPg() || dockerAvailable();
    }

    private static boolean useLocalPg() {
        return "true".equalsIgnoreCase(System.getenv("AUDIT_IT_LOCAL_PG"));
    }

    private static boolean dockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.flyway.enabled", () -> "false");
        if (useLocalPg()) {
            r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
            r.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USERNAME", "postgres"));
            r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        } else {
            r.add("spring.datasource.url", postgres::getJdbcUrl);
            r.add("spring.datasource.username", postgres::getUsername);
            r.add("spring.datasource.password", postgres::getPassword);
        }
    }

    @Autowired
    private AuditDemoService demoService;

    @Autowired
    private AuditService auditService;

    @Autowired
    private AuditLogMapper mapper;

    @Test
    void 修改操作通过注解留痕且可查() {
        String objectId = "S-" + UUID.randomUUID();
        demoService.rename("alice", objectId, "新名称", "旧名称");

        List<AuditLog> logs = mapper.selectByObject("demo_subject", objectId);
        assertThat(logs).hasSize(1);
        AuditLog log = logs.get(0);
        assertThat(log.getAction()).isEqualTo(AuditAction.UPDATE);
        assertThat(log.getOperator()).isEqualTo("alice");
        assertThat(log.getObjectType()).isEqualTo("demo_subject");
        assertThat(log.getObjectId()).isEqualTo(objectId);
        assertThat(log.getResult()).isEqualTo(AuditLog.AuditResult.SUCCESS);
        assertThat(log.getBeforeValue()).contains("旧名称");
        assertThat(log.getAfterValue()).contains("新名称");
        assertThat(log.getId()).isNotNull();
        assertThat(log.getCreatedAt()).isNotNull();
    }

    @Test
    void 新增操作通过注解留痕() {
        String name = "测试科目-" + UUID.randomUUID();
        AuditDemoService.DemoSubject created = demoService.create("bob", name);

        List<AuditLog> logs = mapper.selectByObject("demo_subject", created.id());
        assertThat(logs).hasSize(1);
        AuditLog log = logs.get(0);
        assertThat(log.getAction()).isEqualTo(AuditAction.CREATE);
        assertThat(log.getOperator()).isEqualTo("bob");
        assertThat(log.getAfterValue()).contains(name);
    }

    @Test
    void 失败操作也留痕_result为FAIL() {
        String objectId = "S-FAIL-" + UUID.randomUUID();
        try {
            demoService.deleteFailing("carol", objectId);
        } catch (IllegalStateException expected) {
            // 预期异常
        }

        List<AuditLog> logs = mapper.selectByObject("demo_subject", objectId);
        assertThat(logs).hasSize(1);
        AuditLog log = logs.get(0);
        assertThat(log.getResult()).isEqualTo(AuditLog.AuditResult.FAIL);
        assertThat(log.getFailReason()).contains("演示删除失败");
        assertThat(log.getAction()).isEqualTo(AuditAction.DELETE);
    }

    @Test
    void 敏感凭据在落库前被掩码() {
        String requestId = "req-mask-" + UUID.randomUUID();
        auditService.append("dave", AuditAction.UPDATE, "config", "cfg-1",
                "{\"hmacSecret\":\"super-secret-do-not-log\",\"remark\":\"保留\"}",
                null, requestId, null);

        List<AuditLog> logs = mapper.selectByRequestId(requestId);
        assertThat(logs).hasSize(1);
        AuditLog log = logs.get(0);
        assertThat(log.getBeforeValue()).doesNotContain("super-secret-do-not-log");
        // JSONB 落库后读回带空格格式化，用宽松匹配
        assertThat(log.getBeforeValue()).contains("\"hmacSecret\": \"***\"");
        assertThat(log.getBeforeValue()).contains("\"remark\": \"保留\"");
    }

    @Test
    void 前后值含金额时以字符串保存_无浮点() {
        String requestId = "req-amt-" + UUID.randomUUID();
        auditService.append("erin", AuditAction.CREATE, "voucher", "v-1",
                null, "{\"amount\":\"1234.56\",\"currency\":\"CNY\"}",
                requestId, null);

        List<AuditLog> logs = mapper.selectByRequestId(requestId);
        assertThat(logs).hasSize(1);
        // JSONB 落库后读回带空格格式化；金额以字符串保存，非浮点
        assertThat(logs.get(0).getAfterValue()).contains("\"amount\": \"1234.56\"");
    }
}
