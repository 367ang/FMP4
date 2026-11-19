package com.fmp.accounting.rule.domain;

/**
 * 字段名元数据领域模型（对应表 {@code filter_field_meta}，属主：rule）。
 *
 * <p>条件字段名必须先注册于此（概要设计 §4.3「字段名通过元数据选择，不手输列名」）；
 * V18 起承载目标字段长度/精度元数据（对照 v_tgt_pay_order 实际列定义回填），
 * 供数据规则来源/目标长度/精度相容性校验（P3-06，防执行期截断/精度丢失）。
 *
 * <p>{@code fieldType} 五值：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN，供后续条件类型检查（P2-11）使用；
 * {@code length}/{@code precision} 为目标侧元数据（空 = 不校验）。
 */
public record FilterFieldMeta(
        Long id,
        String fieldName,
        String fieldType,
        String description,
        Integer length,
        Integer precision) {
}
