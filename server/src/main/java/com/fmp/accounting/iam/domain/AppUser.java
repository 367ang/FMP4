package com.fmp.accounting.iam.domain;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 应用用户（iam 表所有权：app_user）。
 *
 * <p>红线：{@code passwordHash} 仅为 BCrypt 哈希，禁止任何明文或可逆形态进入本模型；
 * 且该字段绝不出现在 API 响应与日志中。
 */
public record AppUser(
        Long id,
        String username,
        String passwordHash,
        String displayName,
        boolean enabled,
        Integer version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        List<String> roleCodes
) {
}
