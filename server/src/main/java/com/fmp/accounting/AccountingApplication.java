package com.fmp.accounting;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * FMP4 会计中台后端启动类（模块化单体）。
 *
 * <p>DDL 统一由 Flyway 迁移管理，应用启动不自动改表；MyBatis Mapper 接口
 * 一律以 {@code @Mapper} 注解标注，由 MybatisAutoConfiguration 从根包
 * {@code com.fmp.accounting} 自动扫描注册，XML 按模块分目录存放于
 * {@code classpath:mapper/}。
 *
 * <p>不在本类声明 {@code @MapperScan}：其注册的 MapperScannerConfigurer 会在
 * {@code @WebMvcTest}/{@code @JsonTest} 等切片测试上下文中注册 MapperFactoryBean，
 * 而切片无 SqlSessionFactory，导致上下文加载失败。
 *
 * <p>{@code @EnableScheduling}（P3-11）：启用 job 模块的 worker 运行循环、租约心跳、
 * 超时守护与计划任务调度扫描（均为 {@code @Scheduled}；开关见 {@code fmp.job.*}）。
 */
@SpringBootApplication
@EnableScheduling
public class AccountingApplication {

    public static void main(String[] args) {
        SpringApplication.run(AccountingApplication.class, args);
    }
}
