package com.fmp.accounting.rule.service;

import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestDb;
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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 事件来源受限 SQL 运行期防线集成测试（P4-01BE：安全框架 8 项运行期部分，真实 PostgreSQL）。
 *
 * <p>覆盖包 01 DoD 测试项的运行期部分：慢查询语句超时、返回行数上限、只读数据库账号越权
 * （V24 授权仅 v_tgt_* 视图——读基表/其他表/写操作/DDL 数据库层直接拒绝）。
 * 静态部分（注入/注释/危险函数/多语句）见 {@code SqlGuardTest} 与 {@code EventSourceServiceIT}。
 */
@SpringBootTest
@EnabledIf(value = "com.fmp.accounting.rule.service.EventSourceSqlIT#isAvailable",
        disabledReason = "本机无 Docker 且未启用 EVENT_SOURCE_IT_LOCAL_PG，跳过集成测试")
class EventSourceSqlIT {

    /** V24 只读账号（本地演示口径，与迁移同源） */
    private static final String RO_USERNAME = "fmp_event_ro";
    private static final String RO_PASSWORD = "fmp_event_ro_local_only_change_me";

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
        return "true".equalsIgnoreCase(System.getenv("EVENT_SOURCE_IT_LOCAL_PG"));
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
        // 语句超时压到 1 秒：慢查询用例 ~1s 内被中断（生产默认 10s）
        r.add("fmp.event-source.sql.timeout-seconds", () -> "1");
    }

    @Autowired
    private EventSourceSqlService eventSourceSqlService;

    // ===== 语句超时 =====

    @Test
    void 慢查询语句超时中断() {
        long started = System.currentTimeMillis();
        // 直调执行通道（不经过 SqlGuard——纵深防线：即使配置环节失守，超时仍兜底）
        assertThatThrownBy(() -> eventSourceSqlService.query("SELECT pg_sleep(3)", List.of(), 10))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_EVENT_SOURCE_SQL_EXEC_FAILED");
        assertThat(System.currentTimeMillis() - started).isLessThan(3000);
    }

    // ===== 只读数据库账号（V24：仅 v_tgt_* 视图 SELECT） =====

    @Test
    void 只读账号可读白名单视图但越权被数据库拒绝() throws SQLException {
        String url = useLocalPg() ? TestDb.url() : postgres.getJdbcUrl();
        try (Connection connection = DriverManager.getConnection(url, RO_USERNAME, RO_PASSWORD)) {
            // 白名单视图可读（受只读事务约束的执行通道走本账号）
            try (Statement statement = connection.createStatement();
                 var resultSet = statement.executeQuery("SELECT count(*) FROM v_tgt_pay_order")) {
                assertThat(resultSet.next()).isTrue();
            }
            // 越权读取基表：数据库层直接拒绝
            assertThatThrownBy(() -> {
                try (Statement statement = connection.createStatement()) {
                    statement.executeQuery("SELECT count(*) FROM target_record");
                }
            }).isInstanceOf(SQLException.class);
            // 越权读取其他模块表（主数据）
            assertThatThrownBy(() -> {
                try (Statement statement = connection.createStatement()) {
                    statement.executeQuery("SELECT count(*) FROM subject");
                }
            }).isInstanceOf(SQLException.class);
            // 写操作拒绝（无 UPDATE 权限）
            assertThatThrownBy(() -> {
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("UPDATE v_tgt_pay_order SET amount = 0");
                }
            }).isInstanceOf(SQLException.class);
            // DDL 拒绝（无 CREATE 权限）
            assertThatThrownBy(() -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE ev_ro_probe (id INT)");
                }
            }).isInstanceOf(SQLException.class);
        }
    }

    // ===== 返回行数上限（executor 层 setMaxRows + 包裹 LIMIT 双保险） =====

    @Test
    void 行数上限生效() {
        EventSourceItData.createTargetRow(jdbcTemplate, bizNo(), "2026-11-20", "10.00", "PAY");
        EventSourceItData.createTargetRow(jdbcTemplate, bizNo(), "2026-11-20", "20.00", "PAY");
        EventSourceItData.createTargetRow(jdbcTemplate, bizNo(), "2026-11-20", "30.00", "PAY");

        var result = eventSourceSqlService.query("SELECT target_id FROM v_tgt_pay_order", List.of(), 2);
        assertThat(result.rows()).hasSize(2);
        assertThat(result.truncated()).isTrue();
    }

    // ===== 私有辅助 =====

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private static String bizNo() {
        return "SQLIT-" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }
}
