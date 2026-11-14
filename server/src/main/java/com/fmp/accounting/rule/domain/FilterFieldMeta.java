package com.fmp.accounting.rule.domain;

/**
 * 字段名元数据领域模型（对应表 {@code filter_field_meta}，属主：rule）。
 *
 * <p>本期为最小白名单表：条件字段名必须先注册于此（概要设计 §4.3「字段名通过元数据选择，不手输列名」），
 * P3 将由真实目标字段元数据（{@code v_tgt_<business>} 逻辑视图字段）取代。
 *
 * <p>{@code fieldType} 五值：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN，供后续条件类型检查（P2-11）使用。
 */
public record FilterFieldMeta(
        Long id,
        String fieldName,
        String fieldType,
        String description) {
}
