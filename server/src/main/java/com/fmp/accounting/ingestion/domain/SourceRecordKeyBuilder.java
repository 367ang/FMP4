package com.fmp.accounting.ingestion.domain;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * {@code source_record_key} 生成器（概要设计 §7.6 第 7 条：接口定义声明业务唯一字段，
 * 组合成 {@code source_record_key} 并建立唯一约束）。
 *
 * <p>规则：取接口字段行中 {@code uniqueKeyFlag=true} 的字段，按 {@code uniqueKeyOrder}
 * 升序，字段值以固定分隔符 {@value #SEPARATOR} 依次拼接；字段值缺省（null/未提供）
 * 按空串参与拼接。同一定义、同一取值生成确定的 key，供接口防重唯一约束兜底。
 */
public final class SourceRecordKeyBuilder {

    /** 组合顺序内字段值的固定分隔符（与 K1 演示通道 buildSourceRecordKey 一致） */
    public static final String SEPARATOR = "|";

    private SourceRecordKeyBuilder() {
    }

    /**
     * 按业务唯一键声明拼接 {@code source_record_key}。
     *
     * @param fields 接口全部字段行定义（{@code uniqueKeyFlag} 过滤 + {@code uniqueKeyOrder} 排序在此完成）
     * @param values 记录的字段值（fieldCode → 值；null/缺省视为空串）
     * @return 确定的业务唯一键；无参与字段时返回空串
     */
    public static String build(List<InterfaceFieldDef> fields, Map<String, String> values) {
        return fields.stream()
                .filter(field -> Boolean.TRUE.equals(field.uniqueKeyFlag()))
                .sorted(Comparator.comparing(InterfaceFieldDef::uniqueKeyOrder,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .map(field -> values.get(field.fieldCode()))
                .map(value -> value == null ? "" : value)
                .collect(Collectors.joining(SEPARATOR));
    }
}
