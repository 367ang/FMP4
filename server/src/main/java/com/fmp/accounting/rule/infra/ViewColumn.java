package com.fmp.accounting.rule.infra;

/**
 * 逻辑视图列元数据（information_schema.columns 行；P4-02BE）。
 *
 * <p>会计事件/子事件的账务字段映射与冲销事件关联键两侧字段均须存在于各自逻辑视图，
 * 类型相容按 {@code dataType} 归族判定（数值/字符/日期时间/布尔）。
 */
public record ViewColumn(String columnName, String dataType) {
}
