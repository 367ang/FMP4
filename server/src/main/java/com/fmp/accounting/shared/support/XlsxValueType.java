package com.fmp.accounting.shared.support;

/**
 * 统一导出列的值类型（P5-02）。导出单元格的写入方式由类型决定：
 * <ul>
 *   <li>{@link #TEXT}：字符串单元格，按转义开关处理公式前缀（{@code = + - @}）；</li>
 *   <li>{@link #DECIMAL}：数值单元格（{@code 0.00} 两位小数显示格式），值须为 {@link java.math.BigDecimal}；</li>
 *   <li>{@link #DATE}：日期单元格（{@code yyyy-MM-dd} 显示格式），值须为 {@link java.time.LocalDate}。</li>
 * </ul>
 */
public enum XlsxValueType {
    TEXT,
    DECIMAL,
    DATE
}
