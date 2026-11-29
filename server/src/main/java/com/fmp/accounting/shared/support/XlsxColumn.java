package com.fmp.accounting.shared.support;

import java.util.Objects;

/**
 * 统一导出的列定义（P5-02）：列编码（供调用方对齐行数据下标与列名映射）、标题（表头）
 * 与值类型；TEXT 列可按列关闭公式前缀转义（见 {@link XlsxStreamer}）。
 *
 * @param code                 列编码（仅作调用方标识，不写入表头）
 * @param title                表头标题
 * @param type                 值类型
 * @param escapeFormulaPrefix  该列是否转义公式前缀（默认 {@code true}；全局开关见
 *                             {@link XlsxStreamer#XlsxStreamer(int, boolean)}，两者同时开启才生效）
 */
public record XlsxColumn(String code, String title, XlsxValueType type, boolean escapeFormulaPrefix) {

    public XlsxColumn {
        Objects.requireNonNull(code, "code 不能为空");
        Objects.requireNonNull(title, "title 不能为空");
        Objects.requireNonNull(type, "type 不能为空");
    }

    public XlsxColumn(String code, String title, XlsxValueType type) {
        this(code, title, type, true);
    }

    /** 文本列（转义默认开启）。 */
    public static XlsxColumn text(String code, String title) {
        return new XlsxColumn(code, title, XlsxValueType.TEXT);
    }

    /** 数值列（两位小数显示格式）。 */
    public static XlsxColumn decimal(String code, String title) {
        return new XlsxColumn(code, title, XlsxValueType.DECIMAL);
    }

    /** 日期列（yyyy-MM-dd 显示格式）。 */
    public static XlsxColumn date(String code, String title) {
        return new XlsxColumn(code, title, XlsxValueType.DATE);
    }

    /** 返回关闭公式前缀转义的副本。 */
    public XlsxColumn withoutEscape() {
        return new XlsxColumn(code, title, type, false);
    }
}
