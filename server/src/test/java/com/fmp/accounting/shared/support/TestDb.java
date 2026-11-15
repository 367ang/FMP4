package com.fmp.accounting.shared.support;

import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * 测试数据源统一装配：读取 DB_URL / DB_USERNAME / DB_PASSWORD（本地默认直连 fmp_dev，
 * 当前用户 trust 无密码），并压低连接池，避免多测试上下文缓存耗尽本地/CI PostgreSQL 连接数。
 */
public final class TestDb {

    private TestDb() {
    }

    public static String url() {
        return envOr("DB_URL", "jdbc:postgresql://localhost:5432/fmp_dev");
    }

    public static String username() {
        return envOr("DB_USERNAME", System.getenv().getOrDefault("USER", "postgres"));
    }

    public static String password() {
        return System.getenv().getOrDefault("DB_PASSWORD", "");
    }

    /** 注册数据源（连接池最大 2，按需建立），供 @DynamicPropertySource 复用。 */
    public static void apply(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", TestDb::url);
        r.add("spring.datasource.username", TestDb::username);
        r.add("spring.datasource.password", TestDb::password);
        r.add("spring.datasource.hikari.maximum-pool-size", () -> "2");
        r.add("spring.datasource.hikari.minimum-idle", () -> "0");
    }

    private static String envOr(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
