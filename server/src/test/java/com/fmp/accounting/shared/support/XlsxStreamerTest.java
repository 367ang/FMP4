package com.fmp.accounting.shared.support;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link XlsxStreamer} 单元测试（不启 Spring）：写入 ByteArrayOutputStream 后用
 * XSSFWorkbook 读回，断言表头、行数据、单元格类型与格式、公式前缀转义、行数上限与流式写入。
 */
class XlsxStreamerTest {

    private static final List<XlsxColumn> COLUMNS = List.of(
            XlsxColumn.text("summary", "摘要"),
            XlsxColumn.decimal("amount", "金额"),
            XlsxColumn.date("entryDate", "记账日期"));

    /** 读回字节流为 XSSF 工作簿（便于断言任意单元格）。 */
    private static XSSFWorkbook readBack(ByteArrayOutputStream out) throws IOException {
        return new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()));
    }

    @Test
    void 表头与多行数据读回一致() throws IOException {
        XlsxStreamer streamer = new XlsxStreamer(10_000);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        streamer.write(out, COLUMNS, List.of(
                List.of("销售回款", new BigDecimal("1234.5"), LocalDate.of(2026, 11, 14)),
                List.of("采购付款", new BigDecimal("-99.99"), LocalDate.of(2026, 11, 15))).iterator());

        try (XSSFWorkbook workbook = readBack(out)) {
            Row header = workbook.getSheetAt(0).getRow(0);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("摘要");
            assertThat(header.getCell(1).getStringCellValue()).isEqualTo("金额");
            assertThat(header.getCell(2).getStringCellValue()).isEqualTo("记账日期");

            DataFormatter formatter = new DataFormatter();
            Row row1 = workbook.getSheetAt(0).getRow(1);
            assertThat(row1.getCell(0).getStringCellValue()).isEqualTo("销售回款");
            // DECIMAL 以数值单元格写入且按两位小数显示
            assertThat(row1.getCell(1).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(row1.getCell(1).getNumericCellValue()).isEqualTo(1234.5);
            assertThat(formatter.formatCellValue(row1.getCell(1))).isEqualTo("1234.50");
            // DATE 以日期单元格写入且按 yyyy-MM-dd 显示
            assertThat(row1.getCell(2).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(formatter.formatCellValue(row1.getCell(2))).isEqualTo("2026-11-14");

            Row row2 = workbook.getSheetAt(0).getRow(2);
            assertThat(row2.getCell(0).getStringCellValue()).isEqualTo("采购付款");
            assertThat(row2.getCell(1).getNumericCellValue()).isEqualTo(-99.99);
            assertThat(formatter.formatCellValue(row2.getCell(2))).isEqualTo("2026-11-15");

            assertThat(workbook.getSheetAt(0).getLastRowNum()).isEqualTo(2);
        }
    }

    @Test
    void 空结果只有表头() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new XlsxStreamer(10_000).write(out, COLUMNS, List.<List<?>>of().iterator());

        try (XSSFWorkbook workbook = readBack(out)) {
            assertThat(workbook.getSheetAt(0).getLastRowNum()).isEqualTo(0);
            assertThat(workbook.getSheetAt(0).getRow(0).getCell(0).getStringCellValue()).isEqualTo("摘要");
        }
    }

    @Test
    void 公式前缀文本用quotePrefix样式_忽略前导空白_普通文本不转义() throws IOException {
        List<XlsxColumn> columns = List.of(XlsxColumn.text("note", "备注"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new XlsxStreamer(100).write(out, columns, List.of(
                List.of("=SUM(A1:A9)"),
                List.of(" +cmd"),
                List.of("-负数文本"),
                List.of("@risk"),
                List.of("  前导空白的普通文本"),
                List.of("2026-11-01 正常摘要")).iterator());

        try (XSSFWorkbook workbook = readBack(out)) {
            // 值保持原样（不拼接单引号），以 quote-prefix 样式让 Excel 按文本处理且不显示引号
            assertThat(workbook.getSheetAt(0).getRow(1).getCell(0).getStringCellValue()).isEqualTo("=SUM(A1:A9)");
            assertThat(workbook.getSheetAt(0).getRow(1).getCell(0).getCellStyle().getQuotePrefixed()).isTrue();
            assertThat(workbook.getSheetAt(0).getRow(2).getCell(0).getStringCellValue()).isEqualTo(" +cmd");
            assertThat(workbook.getSheetAt(0).getRow(2).getCell(0).getCellStyle().getQuotePrefixed()).isTrue();
            assertThat(workbook.getSheetAt(0).getRow(3).getCell(0).getStringCellValue()).isEqualTo("-负数文本");
            assertThat(workbook.getSheetAt(0).getRow(3).getCell(0).getCellStyle().getQuotePrefixed()).isTrue();
            assertThat(workbook.getSheetAt(0).getRow(4).getCell(0).getStringCellValue()).isEqualTo("@risk");
            assertThat(workbook.getSheetAt(0).getRow(4).getCell(0).getCellStyle().getQuotePrefixed()).isTrue();
            // 普通文本（含前导空白）原样写出且无 quote-prefix 样式
            assertThat(workbook.getSheetAt(0).getRow(5).getCell(0).getStringCellValue())
                    .isEqualTo("  前导空白的普通文本");
            assertThat(workbook.getSheetAt(0).getRow(5).getCell(0).getCellStyle().getQuotePrefixed()).isFalse();
            assertThat(workbook.getSheetAt(0).getRow(6).getCell(0).getStringCellValue())
                    .isEqualTo("2026-11-01 正常摘要");
            assertThat(workbook.getSheetAt(0).getRow(6).getCell(0).getCellStyle().getQuotePrefixed()).isFalse();
            // 所有文本单元格均为字符串类型，绝不生成公式单元格
            for (int r = 1; r <= 6; r++) {
                assertThat(workbook.getSheetAt(0).getRow(r).getCell(0).getCellType()).isEqualTo(CellType.STRING);
            }
        }
    }

    @Test
    void 按列关闭转义后公式前缀原样写出() throws IOException {
        List<XlsxColumn> columns = List.of(
                XlsxColumn.text("a", "列A"),
                XlsxColumn.text("b", "列B").withoutEscape());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new XlsxStreamer(100).write(out, columns,
                List.<List<?>>of(List.of("=A", "=B")).iterator());

        try (XSSFWorkbook workbook = readBack(out)) {
            // 列开关关闭的列不再转义（无 quote-prefix 样式）
            assertThat(workbook.getSheetAt(0).getRow(1).getCell(0).getStringCellValue()).isEqualTo("=A");
            assertThat(workbook.getSheetAt(0).getRow(1).getCell(0).getCellStyle().getQuotePrefixed()).isTrue();
            assertThat(workbook.getSheetAt(0).getRow(1).getCell(1).getStringCellValue()).isEqualTo("=B");
            assertThat(workbook.getSheetAt(0).getRow(1).getCell(1).getCellStyle().getQuotePrefixed()).isFalse();
        }
    }

    @Test
    void 超过行数上限抛出明确异常() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThatThrownBy(() -> new XlsxStreamer(2)
                .write(out, COLUMNS, List.of(
                        List.of("a", new BigDecimal("1"), LocalDate.of(2026, 1, 1)),
                        List.of("b", new BigDecimal("2"), LocalDate.of(2026, 1, 2)),
                        List.of("c", new BigDecimal("3"), LocalDate.of(2026, 1, 3))).iterator()))
                .isInstanceOf(XlsxRowLimitExceededException.class)
                .hasMessageContaining("2")
                .extracting(e -> ((XlsxRowLimitExceededException) e).getMaxRows())
                .isEqualTo(2L);
    }

    @Test
    void 空值写空单元格() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new XlsxStreamer(10).write(out, COLUMNS,
                List.<List<?>>of(java.util.Arrays.asList(null, null, null)).iterator());

        try (XSSFWorkbook workbook = readBack(out)) {
            Row row = workbook.getSheetAt(0).getRow(1);
            for (int i = 0; i < 3; i++) {
                // 空值单元格读回为 null 或 BLANK
                Cell cell = row.getCell(i);
                assertThat(cell == null || cell.getCellType() == CellType.BLANK).isTrue();
            }
        }
    }

    @Test
    void 五千行流式写入并可完整读回() throws IOException {
        int rowCount = 5_000;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Iterator<List<?>> rows = new Iterator<>() {
            private int current = 0;

            @Override
            public boolean hasNext() {
                return current < rowCount;
            }

            @Override
            public List<?> next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                current++;
                return List.of("摘要-" + current, new BigDecimal(current + ".25"), LocalDate.of(2026, 1, 1));
            }
        };
        new XlsxStreamer(10_000).write(out, COLUMNS, rows);

        try (XSSFWorkbook workbook = readBack(out)) {
            assertThat(workbook.getSheetAt(0).getLastRowNum()).isEqualTo(rowCount);
            assertThat(workbook.getSheetAt(0).getRow(rowCount).getCell(0).getStringCellValue())
                    .isEqualTo("摘要-" + rowCount);
            assertThat(workbook.getSheetAt(0).getRow(rowCount).getCell(1).getNumericCellValue())
                    .isEqualTo(rowCount + 0.25);
        }
    }
}
