package com.fmp.accounting.audit.domain;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * 敏感数据掩码器（红线：敏感凭据不得进入日志）。
 *
 * <p>对写入 audit_log 的前后置文本做键名级掩码：凡 JSON 键名命中敏感词
 * （password/secret/token/credential/authorization 等），其值替换为 {@code "***"}。
 * 该掩码在应用层兜底，不能替代上游业务对敏感字段的源头规避。
 */
public final class SensitiveDataMasker {

    private static final String MASK = "***";

    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password", "passwd", "pwd", "secret", "token", "accessToken", "refreshToken",
            "authorization", "credential", "credentials", "apiKey", "apikey", "privateKey",
            "clientSecret", "hmacSecret", "sessionId"
    );

    /** 匹配 "key":"value" 形式（value 为字符串字面量，不含转义引号的复杂场景） */
    private static final Pattern JSON_KV = Pattern.compile(
            "\"([A-Za-z0-9_\\-]+)\"\\s*:\\s*\"([^\"]*)\""
    );

    private SensitiveDataMasker() {
    }

    /**
     * 对 JSON 文本执行敏感键掩码；非 JSON 或不含敏感键时原样返回。
     *
     * @param jsonText 原始 JSON 文本，可为 {@code null}
     * @return 掩码后文本；输入 {@code null} 返回 {@code null}
     */
    public static String mask(String jsonText) {
        if (jsonText == null || jsonText.isEmpty()) {
            return jsonText;
        }
        return JSON_KV.matcher(jsonText).replaceAll(mr -> {
            String key = mr.group(1);
            if (SENSITIVE_KEYS.contains(key)) {
                return "\"" + key + "\":\"" + MASK + "\"";
            }
            return mr.group();
        });
    }
}
