package com.fmp.accounting.shared.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Jackson 全局序列化约定单测（账务红线第 1 条：金额十进制字符串；§10.1 日期/时间格式）。
 */
// 排除 MyBatis 自动配置：切片测试无 SqlSessionFactory，避免全包 Mapper 扫描导致 BeanCreationException；
// 显式导入被测配置：@JsonTest 切片不加载 main 的 @Configuration，须引入 JacksonConfig 使其生效
@JsonTest(excludeAutoConfiguration = MybatisAutoConfiguration.class)
@Import(JacksonConfig.class)
class JacksonContractTest {

    @Autowired
    private ObjectMapper objectMapper;

    record AmountSample(BigDecimal amount) {
    }

    record DateSample(LocalDate accountingDate, LocalDateTime updatedAt) {
    }

    @Test
    void 金额序列化为十进制字符串且可回读() throws Exception {
        String json = objectMapper.writeValueAsString(new AmountSample(new BigDecimal("12345678901234567890123456.78")));
        assertThat(json).isEqualTo("{\"amount\":\"12345678901234567890123456.78\"}");

        AmountSample parsed = objectMapper.readValue("{\"amount\":\"0.01\"}", AmountSample.class);
        assertThat(parsed.amount()).isEqualByComparingTo(new BigDecimal("0.01"));
    }

    @Test
    void 会计日期yyyyMMdd时间戳ISO8601() throws Exception {
        var sample = new DateSample(LocalDate.of(2026, 11, 14), LocalDateTime.of(2026, 11, 14, 0, 30, 1));
        String json = objectMapper.writeValueAsString(sample);
        assertThat(json).contains("\"accountingDate\":\"2026-11-14\"");
        assertThat(json).contains("\"updatedAt\":\"2026-11-14T00:30:01\"");
    }
}
