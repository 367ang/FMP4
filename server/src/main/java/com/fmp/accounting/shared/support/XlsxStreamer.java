package com.fmp.accounting.shared.support;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

/**
 * 统一导出的流式 xlsx 写入件（P5-02，shared/support，无业务逻辑）。
 *
 * <p>输入 = 有序列定义（{@link XlsxColumn}）+ 行来源（{@link Iterator}，调用方负责
 * 从数据库分批拉取）；输出 = {@link OutputStream}。内部用 POI SXSSF 滑动窗口流式写，
 * 内存中仅保留窗口内的行，写完在 {@code finally} 中 {@link SXSSFWorkbook#dispose()} 清理临时文件。
 *
 * <p><b>调用约定：</b>
 * <ul>
 *   <li>调用方应先用同一查询条件执行 COUNT，再流式导出——避免行数超限异常发生在响应头
 *       （Content-Type / Content-Disposition）已发出之后，客户端只能收到一个损坏的文件；</li>
 *   <li>行来源按列定义顺序给出值：TEXT 列传 {@link String}、DECIMAL 列传 {@link BigDecimal}、
 *       DATE 列传 {@link LocalDate}，{@code null} 写空单元格；类型不符抛
 *       {@link IllegalArgumentException}（编程错误，尽早暴露）；</li>
 *   <li>每个导出请求 new 一个本类实例（持有不可复用的 SXSSF 工作簿），不要复用。</li>
 * </ul>
 *
 * <p><b>安全规则：</b>TEXT 一律字符串单元格，绝不生成公式单元格；对以 {@code = + - @}
 * 开头（忽略前导空白）的文本前置单引号 {@code '}，防止 Excel 公式注入。转义默认开启，
 * 可全局关闭（{@link #XlsxStreamer(int, boolean)}）或按列关闭
 * （{@link XlsxColumn#withoutEscape()}），两者同时开启才生效。
 *
 * <p><b>行数上限：</b>构造参数 {@code maxRows}，超过即抛
 * {@link XlsxRowLimitExceededException}（调用方映射为 422）。
 */
public final class XlsxStreamer {

    /** 日期列显示格式。 */
    private static final String DATE_FORMAT = "yyyy-MM-dd";

    /** 数值列显示格式（Excel 自身精度上限即如此，显示口径与账务一致）。 */
    private static final String DECIMAL_FORMAT = "0.00";

    /** SXSSF 滑动窗口：内存中保留的行数，超出刷到磁盘临时文件。 */
    private static final int WINDOW_SIZE = 200;

    private final int maxRows;
    private final boolean escapeFormulaPrefix;

    /** 行数超限默认上限，可按需覆盖。 */
    public XlsxStreamer(int maxRows) {
        this(maxRows, true);
    }

    /**
     * @param maxRows             行数上限，超过抛 {@link XlsxRowLimitExceededException}
     * @param escapeFormulaPrefix 全局公式前缀转义开关（默认 {@code true}；与列开关同时开启才生效）
     */
    public XlsxStreamer(int maxRows, boolean escapeFormulaPrefix) {
        if (maxRows <= 0) {
            throw new IllegalArgumentException("maxRows 必须为正数");
        }
        this.maxRows = maxRows;
        this.escapeFormulaPrefix = escapeFormulaPrefix;
    }

    /**
     * 写出 xlsx 到输出流（先写表头，再逐行写数据；行数超过 {@code maxRows} 抛
     * {@link XlsxRowLimitExceededException}）。输出流由调用方关闭，本方法只负责写出。
     *
     * @param out     目标输出流（不关闭）
     * @param columns 有序列定义（决定表头与列数）
     * @param rows    行来源迭代器，每行为与列定义顺序对齐的值列表
     * @throws XlsxRowLimitExceededException 行数超过上限
     */
    public void write(OutputStream out, List<XlsxColumn> columns, Iterator<? extends List<?>> rows) {
        Objects.requireNonNull(out, "out 不能为空");
        Objects.requireNonNull(columns, "columns 不能为空");
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("columns 不能为空列表");
        }
        Objects.requireNonNull(rows, "rows 不能为空");

        SXSSFWorkbook workbook = new SXSSFWorkbook(WINDOW_SIZE);
        try {
            CellStyle headerStyle = headerStyle(workbook);
            CellStyle dateStyle = dateStyle(workbook);
            CellStyle decimalStyle = decimalStyle(workbook);

            SXSSFSheet sheet = workbook.createSheet();
            writeHeader(sheet, columns, headerStyle);

            long written = 0;
            while (rows.hasNext()) {
                if (written >= maxRows) {
                    throw new XlsxRowLimitExceededException(maxRows);
                }
                writeRow(sheet.createRow((int) (written + 1)), columns, rows.next(), dateStyle, decimalStyle);
                written++;
            }
            workbook.write(out);
        } catch (IOException e) {
            throw new UncheckedIOException("写出 xlsx 失败", e);
        } finally {
            // SXSSF 滑动窗口会把窗口外的行刷到磁盘临时文件，必须 dispose 清理
            workbook.dispose();
        }
    }

    private void writeHeader(SXSSFSheet sheet, List<XlsxColumn> columns, CellStyle headerStyle) {
        Row header = sheet.createRow(0);
        for (int i = 0; i < columns.size(); i++) {
            Cell cell = header.createCell(i);
            cell.setCellValue(columns.get(i).title());
            cell.setCellStyle(headerStyle);
        }
    }

    private void writeRow(Row row, List<XlsxColumn> columns, List<?> values,
                          CellStyle dateStyle, CellStyle decimalStyle) {
        if (values != null && values.size() > columns.size()) {
            throw new IllegalArgumentException("行值数量 " + values.size() + " 超过列定义数 " + columns.size());
        }
        for (int i = 0; i < columns.size(); i++) {
            Object value = values == null ? null : (i < values.size() ? values.get(i) : null);
            Cell cell = row.createCell(i);
            XlsxColumn column = columns.get(i);
            switch (column.type()) {
                case TEXT -> writeText(cell, (String) value, column);
                case DATE -> writeDate(cell, value, dateStyle);
                case DECIMAL -> writeDecimal(cell, value, decimalStyle);
            }
        }
    }

    private void writeText(Cell cell, String value, XlsxColumn column) {
        if (value == null) {
            return;
        }
        if (escapeFormulaPrefix && column.escapeFormulaPrefix() && startsWithFormulaPrefix(value)) {
            // 忽略前导空白后命中公式前缀（= + - @）即前置单引号；单元格仍是字符串，绝不生成公式
            cell.setCellValue("'" + value);
            return;
        }
        cell.setCellValue(value);
    }

    private void writeDate(Cell cell, Object value, CellStyle dateStyle) {
        if (value == null) {
            return;
        }
        if (!(value instanceof LocalDate date)) {
            throw new IllegalArgumentException("DATE 列的值须为 LocalDate，实际：" + value.getClass().getName());
        }
        cell.setCellValue(date);
        cell.setCellStyle(dateStyle);
    }

    private void writeDecimal(Cell cell, Object value, CellStyle decimalStyle) {
        if (value == null) {
            return;
        }
        if (!(value instanceof BigDecimal decimal)) {
            throw new IllegalArgumentException("DECIMAL 列的值须为 BigDecimal，实际：" + value.getClass().getName());
        }
        cell.setCellValue(decimal.doubleValue());
        cell.setCellStyle(decimalStyle);
    }

    private static boolean startsWithFormulaPrefix(String value) {
        String trimmed = value.stripLeading();
        return !trimmed.isEmpty()
                && (trimmed.charAt(0) == '=' || trimmed.charAt(0) == '+'
                        || trimmed.charAt(0) == '-' || trimmed.charAt(0) == '@');
    }

    private static CellStyle headerStyle(SXSSFWorkbook workbook) {
        Font bold = workbook.createFont();
        bold.setBold(true);
        CellStyle style = workbook.createCellStyle();
        style.setFont(bold);
        style.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }

    private static CellStyle dateStyle(SXSSFWorkbook workbook) {
        CellStyle style = workbook.createCellStyle();
        style.setDataFormat(workbook.createDataFormat().getFormat(DATE_FORMAT));
        return style;
    }

    private static CellStyle decimalStyle(SXSSFWorkbook workbook) {
        CellStyle style = workbook.createCellStyle();
        style.setDataFormat(workbook.createDataFormat().getFormat(DECIMAL_FORMAT));
        return style;
    }
}
