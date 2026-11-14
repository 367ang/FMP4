package com.fmp.accounting.iam.domain;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 已认证主体的会话快照：写入 Spring Session（Redis），并作为 {@code /api/v1/auth/me} 响应。
 *
 * <p>注意：不含任何凭据字段（无 passwordHash），可安全序列化进会话。
 * Spring Session Redis 默认使用 JDK 序列化，因此实现 {@link Serializable}。
 */
public record LoginUser(Long id, String username, String displayName, List<String> roles)
        implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
