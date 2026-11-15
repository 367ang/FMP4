package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.shared.support.TestDb;

import com.fmp.accounting.masterdata.api.ValueSetCreateRequest;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 值集幂等创建与分页集成测试（P1-04-a，真实 PostgreSQL）。
 *
 * <p>运行模式与 {@code AuditServiceIT} 一致：本地 PG（{@code FMP_IT_LOCAL_PG=true}，
 * 兼容旧变量 {@code AUDIT_IT_LOCAL_PG}）或 Docker Testcontainers；两者皆不可用则跳过。
 */
@SpringBootTest
@EnabledIf(value = "com.fmp.accounting.masterdata.service.ValueSetServiceIT#isAvailable", disabledReason = "本机无 Docker 且未启用本地 PG，跳过集成测试")
class ValueSetServiceIT {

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
        return "true".equalsIgnoreCase(System.getenv("FMP_IT_LOCAL_PG"))
                || "true".equalsIgnoreCase(System.getenv("AUDIT_IT_LOCAL_PG"));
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
        if (useLocalPg()) {
            TestDb.apply(r);
        } else {
            r.add("spring.datasource.url", postgres::getJdbcUrl);
            r.add("spring.datasource.username", postgres::getUsername);
            r.add("spring.datasource.password", postgres::getPassword);
        }
    }

    @Autowired
    private ValueSetService valueSetService;

    @Test
    void 同一requestId重放返回首次创建结果() {
        String requestId = "it-" + UUID.randomUUID();
        String code = "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        var request = new ValueSetCreateRequest(code, "集成测试值集", null, "FREE", null, null, requestId);

        var first = valueSetService.create(request);
        var replayed = valueSetService.create(request);

        assertThat(replayed.id()).isEqualTo(first.id());
        assertThat(replayed.code()).isEqualTo(code);
        assertThat(replayed.version()).isEqualTo(0);
    }

    @Test
    void requestId不同而code重复返回409冲突() {
        String code = "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        valueSetService.create(new ValueSetCreateRequest(code, "首次", null, "FREE", null, null, "it-" + UUID.randomUUID()));

        assertThatThrownBy(() -> valueSetService.create(
                new ValueSetCreateRequest(code, "重复编码", null, "FREE", null, null, "it-" + UUID.randomUUID())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VALUE_SET_CODE_DUPLICATED");
    }

    @Test
    void 分页查询返回包裹结构() {
        String code = "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        valueSetService.create(new ValueSetCreateRequest(code, "分页验证", null, "FREE", null, null, "it-" + UUID.randomUUID()));

        var pageRequest = new PageRequest();
        pageRequest.setPage(1);
        pageRequest.setPageSize(10);
        var page = valueSetService.page(code, pageRequest);

        assertThat(page.total()).isGreaterThanOrEqualTo(1);
        assertThat(page.page()).isEqualTo(1);
        assertThat(page.pageSize()).isEqualTo(10);
        assertThat(page.list()).anyMatch(v -> v.code().equals(code));
    }

    @Test
    void 有效期倒置返回400() {
        var request = new ValueSetCreateRequest(
                "IT_BAD_PERIOD", "有效期倒置", null, "FREE",
                java.time.LocalDate.of(2027, 1, 1), java.time.LocalDate.of(2026, 1, 1),
                "it-" + UUID.randomUUID());
        assertThatThrownBy(() -> valueSetService.create(request))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VALUE_SET_INVALID_PERIOD");
    }

    @Test
    void 模糊搜索通配符按字面匹配() {
        String code = "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        valueSetService.create(new ValueSetCreateRequest(code, "通配符验证", null, "FREE", null, null, "it-" + UUID.randomUUID()));

        var pageRequest = new PageRequest();
        pageRequest.setPage(1);
        pageRequest.setPageSize(100);

        // 查询实现为 POSITION（字面包含）：% 只匹配含 % 的 code，_ 只匹配含 _ 的 code；
        // 不得像 LIKE '%...%' 那样把 %/_ 解释为通配符
        assertThat(valueSetService.page("%", pageRequest).list())
                .allMatch(v -> v.code().contains("%"));
        assertThat(valueSetService.page("_", pageRequest).list())
                .allMatch(v -> v.code().contains("_"));
    }
}
