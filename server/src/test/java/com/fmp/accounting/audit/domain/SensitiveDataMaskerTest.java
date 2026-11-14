package com.fmp.accounting.audit.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 敏感数据掩码器单元测试（红线：敏感凭据不得进入日志）。
 */
class SensitiveDataMaskerTest {

    @Test
    void null输入原样返回() {
        assertThat(SensitiveDataMasker.mask(null)).isNull();
    }

    @Test
    void 空串原样返回() {
        assertThat(SensitiveDataMasker.mask("")).isEmpty();
    }

    @Test
    void 非敏感字段原样保留() {
        String json = "{\"name\":\"应收账款\",\"amount\":\"1000.00\"}";
        assertThat(SensitiveDataMasker.mask(json)).isEqualTo(json);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "password", "passwd", "pwd", "secret", "token",
            "accessToken", "refreshToken", "authorization", "credential",
            "apiKey", "privateKey", "clientSecret", "hmacSecret", "sessionId"
    })
    void 敏感键值被掩码(String key) {
        String json = "{\"" + key + "\":\"real-secret-value\",\"other\":\"keep\"}";
        String masked = SensitiveDataMasker.mask(json);
        assertThat(masked).contains("\"" + key + "\":\"***\"");
        assertThat(masked).doesNotContain("real-secret-value");
        assertThat(masked).contains("\"other\":\"keep\"");
    }

    @Test
    void 多敏感键同时掩码() {
        String json = "{\"password\":\"p1\",\"token\":\"t1\",\"name\":\"keep\"}";
        String masked = SensitiveDataMasker.mask(json);
        assertThat(masked).doesNotContain("p1").doesNotContain("t1");
        assertThat(masked).contains("\"name\":\"keep\"");
    }

    @Test
    void 嵌套JSON中的敏感键也被掩码() {
        String json = "{\"auth\":{\"password\":\"secret123\"}}";
        String masked = SensitiveDataMasker.mask(json);
        assertThat(masked).doesNotContain("secret123");
    }

    @Test
    void 金额字段不受影响() {
        String json = "{\"amount\":\"99999999.99\",\"currency\":\"CNY\"}";
        assertThat(SensitiveDataMasker.mask(json)).isEqualTo(json);
    }
}
