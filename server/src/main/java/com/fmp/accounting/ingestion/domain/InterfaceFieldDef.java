package com.fmp.accounting.ingestion.domain;

import java.time.OffsetDateTime;

/**
 * 接口字段行领域模型（对应表 {@code interface_field_def}，属主：ingestion）。
 *
 * <p>字段元数据供接口层验证（类型、必输、长度、精度、枚举值集）与下游
 * 数据规则/页面选择使用（概要设计 §11.3）。
 *
 * <p>{@code scope} 两值：HEADER（头信息）/ LINE（行信息）；
 * {@code fieldType} 五值：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN（数据库 CHECK 与 service 校验共同兜底）；
 * {@code valueSetCode} 引用 masterdata 值集编码，仅 CHAR 类型可配置，有效性由发布前校验兜底；
 * {@code uniqueKeyFlag/uniqueKeyOrder} 声明业务唯一键：参与组合的字段按序号升序
 * 拼接为 {@code source_record_key}（见 {@link SourceRecordKeyBuilder}）。
 */
public record InterfaceFieldDef(
        Long id,
        Long interfaceId,
        String fieldCode,
        String fieldName,
        String scope,
        String fieldType,
        Boolean required,
        Integer length,
        Integer precision,
        String valueSetCode,
        Boolean uniqueKeyFlag,
        Integer uniqueKeyOrder,
        Integer displayOrder,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
