package com.fmp.accounting.shared.support;

import org.junit.jupiter.api.Tag;

/**
 * 测试标记常量：区分「本地可直连中间件」与「CI Testcontainers」。
 */
public final class TestTags {

    /**
     * 直连本地真实中间件（fmp_dev PG / Redis / Kafka / MinIO）的集成测试。
     * 本机无 docker、Testcontainers 不可用时以此验证；CI 可同跑。
     */
    public static final String LOCAL = "local";

    /**
     * Testcontainers（真实 PostgreSQL 容器）集成测试。本机无 docker 时由
     * {@code @DisabledIfDockerUnavailable} 跳过；CI（有 docker）执行。
     */
    public static final String TESTCONTAINERS = "testcontainers";

    private TestTags() {
    }
}
