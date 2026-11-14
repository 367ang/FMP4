package com.fmp.accounting.shared.config;

import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateDeserializer;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateTimeDeserializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateSerializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateTimeSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 全局 Jackson 约定（概要设计 §10.1，账务红线第 1 条）：
 *
 * <ul>
 *   <li>金额：{@link BigDecimal} 一律序列化为十进制字符串，禁止浮点参与账务计算；</li>
 *   <li>会计日期：{@link LocalDate} 统一 {@code yyyy-MM-dd}；</li>
 *   <li>时间戳：{@link LocalDateTime} 统一 ISO 8601（{@code yyyy-MM-dd'T'HH:mm:ss}）。</li>
 * </ul>
 */
@Configuration
public class JacksonConfig {

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer accountingJacksonCustomizer() {
        return builder -> builder
                // 金额红线：BigDecimal → 十进制字符串（ToStringSerializer 防科学计数法）
                .serializerByType(BigDecimal.class, ToStringSerializer.instance)
                // 会计日期：LocalDate → yyyy-MM-dd
                .serializerByType(LocalDate.class, new LocalDateSerializer(DATE_FORMATTER))
                .deserializerByType(LocalDate.class, new LocalDateDeserializer(DATE_FORMATTER))
                // 时间戳：LocalDateTime → ISO 8601
                .serializerByType(LocalDateTime.class, new LocalDateTimeSerializer(DATE_TIME_FORMATTER))
                .deserializerByType(LocalDateTime.class, new LocalDateTimeDeserializer(DATE_TIME_FORMATTER));
    }
}
