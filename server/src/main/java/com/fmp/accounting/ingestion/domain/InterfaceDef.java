package com.fmp.accounting.ingestion.domain;

import java.time.OffsetDateTime;

/**
 * 接口定义头领域模型（对应表 {@code interface_def}，属主：ingestion）。
 *
 * <p>声明一个上游接口的稳定业务标识；字段行见 {@link InterfaceFieldDef}，
 * 业务唯一键由字段行的 {@code uniqueKeyFlag/uniqueKeyOrder} 组合声明，
 * 拼接为确定的 {@code source_record_key}（概要设计 §7.3 / §7.6 第 7 条）。
 *
 * <p>{@code status} 复用 rule 模块 {@code ConfigStatus} 字符串值（DRAFT/FROZEN/DISABLED），
 * 数据库以 VARCHAR 存储，由 service 层校验兜底；一期仅维护 DRAFT 草稿，
 * 发布流转归后续票（FROZEN 语义为「已发布」）。
 */
public record InterfaceDef(
        Long id,
        String code,
        String name,
        String description,
        String status,
        String requestId,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
