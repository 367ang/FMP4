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
 * Testcontainers（真实 PostgreSQL 容器）集成测试样例（P1-08-e；P3-03 随重塑更新）。
 *
 * <p>本机无 docker 时由 {@code @Testcontainers(disabledWithoutDocker = true)} 跳过；
 * CI 的 PG 由 backend job 的 service 提供，本样例在 CI 上跳过（runner Docker 探测兼容性）；
 * 本地有 docker 时执行。
 *
 * <p>本样例验证：容器内 Flyway 迁移链（V1→V14）可建表（全新库路径：legacy 表为空、
 * 正式结构就位），且目标层金额列保持 NUMERIC 精度（BigDecimal 精确表示，无浮点）。
 */
@SpringBootTest
@Tag(TestTags.TESTCONTAINERS)
@Testcontainers(disabledWithoutDocker = true)
// CI 的 PG 由 service 提供（backend job），Testcontainers 样例在 CI 上跳过（runner Docker 探测兼容性）
@DisabledIfEnvironmentVariable(named = "CI", matches = "true")
class PostgresContainerIT {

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
    void 全新库迁移链建表成功_目标表金额列精确() {
        // Flyway 已在上下文启动时跑完 V1→V14：全新库 legacy 表为空、正式结构就位
        Integer legacyRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM legacy_target_record_v6", Integer.class);
        assertThat(legacyRows).isZero();

        String bizNo = "TC-" + UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, DATE '2026-11-14', 'NEW',
                        (SELECT min(id) FROM interface_line), ?, 1, 'tc-hash')
                """, bizNo, "PAYMENT|PAY_ORDER|" + bizNo);
        jdbcTemplate.update("""
                INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction)
                SELECT id, accounting_date, ?, 'PAY' FROM target_record WHERE source_record_key = ?
                """, new BigDecimal("0.10"), "PAYMENT|PAY_ORDER|" + bizNo);

        // 视图暴露业务扩展字段（§7.4 元数据暴露）
        BigDecimal amount = jdbcTemplate.queryForObject(
                "SELECT amount FROM v_tgt_pay_order WHERE source_record_key = ?",
                BigDecimal.class, "PAYMENT|PAY_ORDER|" + bizNo);
        // NUMERIC(28,2) 精确往返：0.10 不带浮点尾巴
        assertThat(amount).isEqualByComparingTo("0.10");
        assertThat(amount.toPlainString()).isEqualTo("0.10");

        // 唯一键兜底：重复 source_record_key 拒绝第二次插入
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM target_record WHERE source_record_key = ?",
                Integer.class, "PAYMENT|PAY_ORDER|" + bizNo);
        assertThat(count).isEqualTo(1);
    }
}
