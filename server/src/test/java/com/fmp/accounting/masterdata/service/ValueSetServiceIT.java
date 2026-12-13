package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.shared.support.TestDb;

import com.fmp.accounting.masterdata.api.ValueSetCreateRequest;
import com.fmp.accounting.masterdata.api.ValueSetResponse;
import com.fmp.accounting.masterdata.api.ValueSetStatusRequest;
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
import java.util.Comparator;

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
        var page = valueSetService.page(code, null, null, pageRequest);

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
        assertThat(valueSetService.page("%", null, null, pageRequest).list())
                .allMatch(v -> v.code().contains("%"));
        assertThat(valueSetService.page("_", null, null, pageRequest).list())
                .allMatch(v -> v.code().contains("_"));
    }

    // ===== 列表排序契约（ADR-0010，Testcontainers/本地 PG 排序结果断言）=====

    @Test
    void 排序白名单升降序与默认序() {
        String prefix = "ITS_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String codeA = prefix + "_A";
        String codeB = prefix + "_B";
        String codeC = prefix + "_C";
        // 编码序与名称序刻意错开：编码升序 A,B,C；名称（AA,BB,CC）对应 C,B,A；C 为 SIMILAR
        var a = valueSetService.create(new ValueSetCreateRequest(codeA, "CC", null, "FREE", null, null, "it-" + UUID.randomUUID()));
        valueSetService.create(new ValueSetCreateRequest(codeB, "BB", null, "FREE", null, null, "it-" + UUID.randomUUID()));
        valueSetService.create(new ValueSetCreateRequest(codeC, "AA", null, "SIMILAR", null, null, "it-" + UUID.randomUUID()));
        // A 停用（version 0→1，effective_to 置当日）：status 排序按停用态派生
        valueSetService.disable(a.id(), new ValueSetStatusRequest(0));

        var pageRequest = new PageRequest();
        pageRequest.setPage(1);
        pageRequest.setPageSize(10);

        // 全空 = 默认编码序（与未引入排序参数前一致）
        assertThat(valueSetService.page(prefix, null, null, pageRequest).list())
                .extracting(ValueSetResponse::code)
                .containsExactly(codeA, codeB, codeC);

        // 编码升降序
        assertThat(valueSetService.page(prefix, "code", "asc", pageRequest).list())
                .extracting(ValueSetResponse::code).containsExactly(codeA, codeB, codeC);
        assertThat(valueSetService.page(prefix, "code", "desc", pageRequest).list())
                .extracting(ValueSetResponse::code).containsExactly(codeC, codeB, codeA);

        // 名称升降序（与编码序错开，证明排序确实生效）
        assertThat(valueSetService.page(prefix, "name", "asc", pageRequest).list())
                .extracting(ValueSetResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(valueSetService.page(prefix, "name", "desc", pageRequest).list())
                .extracting(ValueSetResponse::code).containsExactly(codeA, codeB, codeC);

        // 定义类型升降序（FREE < SIMILAR；A/B 并列 FREE，只断言边界）
        assertThat(valueSetService.page(prefix, "definitionType", "asc", pageRequest).list())
                .extracting(ValueSetResponse::code).last().isEqualTo(codeC);
        assertThat(valueSetService.page(prefix, "definitionType", "desc", pageRequest).list())
                .extracting(ValueSetResponse::code).first().isEqualTo(codeC);

        // 停用态升降序：启用在前、停用在后（同键并列次序不保证，只断言边界）
        assertThat(valueSetService.page(prefix, "status", "asc", pageRequest).list())
                .extracting(ValueSetResponse::code).last().isEqualTo(codeA);
        assertThat(valueSetService.page(prefix, "status", "desc", pageRequest).list())
                .extracting(ValueSetResponse::code).first().isEqualTo(codeA);

        // 版本：A 停用后 version=1，其余 0（升序停用态在末尾）
        assertThat(valueSetService.page(prefix, "version", "asc", pageRequest).list())
                .extracting(ValueSetResponse::code).last().isEqualTo(codeA);

        // 更新时间升/降序（并列时间次序不保证，断言整体有序）
        assertThat(valueSetService.page(prefix, "updatedAt", "asc", pageRequest).list())
                .extracting(ValueSetResponse::updatedAt).isSorted();
        assertThat(valueSetService.page(prefix, "updatedAt", "desc", pageRequest).list())
                .extracting(ValueSetResponse::updatedAt)
                .isSortedAccordingTo(Comparator.reverseOrder());

        // 白名单外值（service 直调绕过 Controller 校验）失败安全：落入默认编码序
        assertThat(valueSetService.page(prefix, "bogus", "desc", pageRequest).list())
                .extracting(ValueSetResponse::code).containsExactly(codeA, codeB, codeC);
    }
}
