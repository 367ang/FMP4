package com.fmp.accounting.iam.domain;

import java.time.OffsetDateTime;

/**
 * 应用角色（iam 表所有权：app_role）。一期最小权限模型：角色即 Spring Security GrantedAuthority。
 */
public record AppRole(
        Long id,
        String code,
        String name,
        String description,
        Integer version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
