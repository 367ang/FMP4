package com.fmp.accounting.rule.infra;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/**
 * 事件来源受限 SQL 独立数据源装配（P4-01BE：安全框架 8 项之「运行时只读数据库账号」）。
 *
 * <p>模式二受限 SQL 的执行（样本预览/校验/后续执行批选数）经本数据源连接：
 * {@code fmp.event-source.datasource.*} 注入只读账号 {@code fmp_event_ro}（V24 迁移创建，
 * 仅授予 v_tgt_* 逻辑视图 SELECT——越权读取非白名单表在数据库侧直接拒绝，与应用层
 * SqlGuard 白名单构成纵深防线，概要设计 §5.4-2）。
 *
 * <p>本地开发/测试未注入 {@code fmp.event-source.datasource.url} 时回退主库连接参数自建
 * 池（按 {@code spring.datasource.*} 属性值复制，不注入主数据源 bean——避免 Flyway 与
 * 本 bean 的初始化循环）；回退后仍受只读事务 + SqlGuard 白名单 + 语句超时 + 行数上限
 * 约束，账号层是额外一道防线而非唯一防线。MyBatis 既有 Mapper 走主数据源，不受影响。
 */
@Configuration
public class EventSourceDataSourceConfig {

    /** 只读数据源连接池上限（受限 SQL 低频管理操作，压低占用） */
    private static final int MAX_POOL_SIZE = 2;

    /**
     * 事件来源只读数据源属性（前缀 {@code fmp.event-source.datasource}）。
     */
    @Bean
    @ConfigurationProperties("fmp.event-source.datasource")
    public DataSourceProperties eventSourceDataSourceProperties() {
        return new DataSourceProperties();
    }

    /**
     * 事件来源受限 SQL 执行数据源：配置了只读账号时建独立 Hikari 池，否则按主库连接参数
     * 自建回退池（本地开发/测试口径，见类注释）。
     */
    @Bean("eventSourceDataSource")
    public DataSource eventSourceDataSource(
            @Qualifier("eventSourceDataSourceProperties") DataSourceProperties eventSourceProperties,
            @Value("${spring.datasource.url:}") String primaryUrl,
            @Value("${spring.datasource.username:}") String primaryUsername,
            @Value("${spring.datasource.password:}") String primaryPassword) {
        DataSourceProperties properties = eventSourceProperties;
        if (properties.getUrl() == null || properties.getUrl().isBlank()) {
            // 未配置只读账号：按主库连接参数自建回退池（不注入主数据源 bean，避免初始化循环）
            properties = new DataSourceProperties();
            properties.setUrl(primaryUrl);
            properties.setUsername(primaryUsername);
            properties.setPassword(primaryPassword);
        }
        HikariDataSource dataSource = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        dataSource.setMaximumPoolSize(MAX_POOL_SIZE);
        dataSource.setPoolName("event-source-readonly");
        // 绑定变量以未指定类型（UNKNOWN）发送：受限 SQL 的参数按上下文类型推断
        // （如 numeric 列比较、LIKE 文本），避免 String 参数一律 varchar 引发类型不匹配
        dataSource.addDataSourceProperty("stringtype", "unspecified");
        return dataSource;
    }
}
