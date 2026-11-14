package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * rule_release Mapper 集成测试（P2-01：证明表可访问 + 唯一约束兜底）。
 *
 * <p>运行模式：本机无 docker，直连本地真实 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code RULE_RELEASE_IT_LOCAL=true} 启用。
 *
 * <p>Flyway 保持 enabled：启动时对本地库补跑 V7__rule_release.sql（迁移正确性由真实库兜底）。
 *
 * <p>数据隔离：每个用例用 UUID/随机数生成唯一 configType/configId，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.rule.infra.ReleaseMapperIT#isLocalPgEnabled",
        disabledReason = "未设置 RULE_RELEASE_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class ReleaseMapperIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("RULE_RELEASE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        // 保持 Flyway enabled：真实库补跑 V7，迁移可执行性由本测试兜底
    }

    @Autowired
    private ReleaseMapper mapper;

    @Test
    void 插入并读回一条发布快照() {
        String configType = "IT-" + UUID.randomUUID();
        Long configId = randomConfigId();
        Release release = newRelease(configType, configId, 1,
                "{\"subjectCode\":\"1001\",\"direction\":\"DR\",\"amount\":\"1234.56\"}");

        int rows = mapper.insert(release);
        assertThat(rows).isEqualTo(1);

        List<Release> list = mapper.selectByConfig(configType, configId);
        assertThat(list).hasSize(1);

        Release read = list.get(0);
        assertThat(read.releaseId()).isNotNull();
        assertThat(read.configType()).isEqualTo(configType);
        assertThat(read.configId()).isEqualTo(configId);
        assertThat(read.versionNo()).isEqualTo(1);
        // JSONB 落库后读回带空格格式化，用宽松匹配
        assertThat(read.contentJson()).contains("\"subjectCode\": \"1001\"");
        assertThat(read.contentHash()).isEqualTo("0".repeat(64));
        assertThat(read.dependencyJson()).contains("\"valueSet\": \"v1\"");
        assertThat(read.effectiveFrom()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(read.effectiveTo()).isNull();
        assertThat(read.operator()).isEqualTo("agent-1");
        assertThat(read.createdAt()).isNotNull();
    }

    @Test
    void 同一配置线版本号唯一_重复插入被数据库拦截() {
        String configType = "IT-" + UUID.randomUUID();
        Long configId = randomConfigId();

        mapper.insert(newRelease(configType, configId, 7,
                "{\"subjectCode\":\"1001\"}"));
        // 唯一键为 (config_type, config_id, version_no)，内容不同也须拦截
        assertThatThrownBy(() -> mapper.insert(newRelease(configType, configId, 7,
                "{\"subjectCode\":\"1002\"}")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static Release newRelease(String configType, Long configId, int versionNo, String contentJson) {
        return new Release(null, configType, configId, versionNo,
                contentJson,
                "0".repeat(64),
                "{\"valueSet\":\"v1\",\"voucherTemplate\":\"v2\"}",
                LocalDate.of(2026, 11, 1),
                null,
                "agent-1",
                null);
    }

    private static Long randomConfigId() {
        return ThreadLocalRandom.current().nextLong(1, 1_000_000_000L);
    }
}
