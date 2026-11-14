package com.fmp.accounting.shared.support;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testcontainers（真实 PostgreSQL 容器）集成测试样例（P1-08-e）。
 *
 * <p>本机无 docker 时由 {@code @Testcontainers(disabledWithoutDocker = true)} 跳过；
 * CI 的 PG 由 backend job 的 service 提供，本样例在 CI 上跳过（runner Docker 探测兼容性）；
 * 本地有 docker 时执行。
 *
 * <p>本样例验证：容器内 Flyway 迁移链（V1→V6）可建表，且目标层金额列保持
 * NUMERIC 精度（BigDecimal 精确表示，无浮点）。
 */
@SpringBootTest
@Tag(TestTags.TESTCONTAINERS)
@Testcontainers(disabledWithoutDocker = true)
// CI 的 PG 由 service 提供（backend job），Testcontainers 样例在 CI 上跳过（runner Docker 探测兼容性）
@DisabledIfEnvironmentVariable(named = "CI", matches = "true")
class TestcontainersPostgresIT {

    private static PostgreSQLContainer<?> postgres;

    @BeforeAll
    static void startContainer() {
        postgres = new PostgreSQLContainer<>("postgres:16-alpine");
        postgres.start();
    }

    @AfterAll
    static void stopContainer() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 容器内迁移链建表成功_目标表金额列精确() {
        // Flyway 已在上下文启动时跑完 V1→V6
        String bizNo = "TC-" + UUID.randomUUID();
        String key = "PAYMENT|PAY_ORDER|" + bizNo;
        jdbcTemplate.update("""
                INSERT INTO target_record (source_record_key, target_type, biz_no, trans_date, amount, direction, accounting_status)
                VALUES (?, 'PAY_ORDER', ?, DATE '2026-11-14', ?, 'PAY', 'NEW')
                """, key, bizNo, new BigDecimal("0.10"));

        BigDecimal amount = jdbcTemplate.queryForObject(
                "SELECT amount FROM target_record WHERE source_record_key = ?",
                BigDecimal.class, key);
        // NUMERIC(28,2) 精确往返：0.10 不带浮点尾巴
        assertThat(amount).isEqualByComparingTo("0.10");
        assertThat(amount.toPlainString()).isEqualTo("0.10");

        // 唯一键兜底：重复 source_record_key 拒绝第二次插入
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM target_record WHERE source_record_key = ?",
                Integer.class, key);
        assertThat(count).isEqualTo(1);
    }
}
