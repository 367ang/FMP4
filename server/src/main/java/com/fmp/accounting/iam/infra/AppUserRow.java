package com.fmp.accounting.iam.infra;

import java.time.OffsetDateTime;

/**
 * 数据库行映射（AppUser 拆分为：用户行 + 角色编码列表两段查询）。
 * 仅 infra 层使用的中间结构，避免 MyBatis 对 record 构造器 + 数组类型的复杂映射。
 */
public record AppUserRow(
        Long id,
        String username,
        String passwordHash,
        String displayName,
        Boolean enabled,
        Integer version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
