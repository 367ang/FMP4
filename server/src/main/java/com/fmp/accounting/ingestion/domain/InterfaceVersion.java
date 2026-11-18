package com.fmp.accounting.ingestion.domain;

import java.time.OffsetDateTime;

/**
 * 接口发布版本（对应表 {@code interface_version}，属主：ingestion）。
 *
 * <p>发布（DRAFT→FROZEN）时生成，不可变：content_json 内联头定义 + 全部字段行快照，
 * content_hash 为规范序列化（shared/support/CanonicalJson 单源）后的 SHA-256；
 * version_no 同接口内递增（max+1），旧版本行永久保留（概要设计 §5.2）。
 */
public record InterfaceVersion(
        Long id,
        Long interfaceId,
        Integer versionNo,
        String contentJson,
        String contentHash,
        String operator,
        OffsetDateTime createdAt) {
}
