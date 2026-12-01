package com.fmp.accounting.reporting.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryKind;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherFamily;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.posting.service.VoucherPostingService;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 科目余额表导出端点集成测试（工单 04，§10.3 统一导出，S1 HTTP 边界）：
 * 导出 xlsx 解析后的行集 = 同条件在线分页 JSON 全部行（逐行逐列，方向列按中文文案比较，
 * 一级/二级/三级 level 各一例、DAY 与 MONTH 各一例）、超限 422 统一错误体（行数上限经
 * @DynamicPropertySource 调低为 5）、空结果只有表头、Content-Disposition 文件名含报表名与期间、
 * 公式前缀转义对科目列生效。行已在服务层内存聚合（范围受日 ≤31 天 / 月 ≤12 月约束），无需 keyset。
 */
@AutoConfigureMockMvc(addFilters = false)
class SubjectBalanceExportIT extends AbstractPostingIT {

    /** 专用测试期间（远离业务期间，2098-12～2099-02 三个月） */
    private static final LocalDate DEC_DATE = LocalDate.of(2098, 12, 15);
    private static final LocalDate JAN_DATE = LocalDate.of(2099, 1, 15);
    private static final LocalDate FEB_DATE = LocalDate.of(2099, 2, 10);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;

    private final ObjectMapper json = new ObjectMapper();
    private final DataFormatter formatter = new DataFormatter();

    @DynamicPropertySource
    static void exportProps(DynamicPropertyRegistry r) {
        r.add("fmp.export.max-rows", () -> "5");
    }

    // ------------------------------------------------------------- 科目链夹具（照 SubjectBalanceReportIT）

    /** 随机前缀科目链：一级 → 二级 → 两个末级三级（A 链），另建单链 B 作贷方对侧 */
    private record Chain(String l1Code, String l2Code, String l3a1Code, String l3a2Code) {
    }

    private Chain chain() {
        String base = "RB" + uuid();
        long l1 = insertSubject(base + "2", 1, null);
        long l2 = insertSubject(base + "21", 2, l1);
        long l3a1 = insertSubject(base + "211", 3, l2);
        long l3a2 = insertSubject(base + "212", 3, l2);
        return new Chain(base + "2", base + "21", base + "211", base + "212");
    }

    private long insertSubject(String code, int level, Long parentId) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status, parent_id)
                VALUES (?, '余额表科目', ?, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN', ?)
                """, code, level, parentId);
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, code);
    }

    private EntryLineDraft balanceLine(long subjectId, Direction direction, String amount) {
        return new EntryLineDraft(subjectId, "RB-SNAP", "余额表科目", direction,
                new BigDecimal(amount), "CNY", targetRecordId(), ruleReleaseId(), null);
    }

    /** 系统凭证（NORMAL）落库并投影（数据只经 subject_daily_activity 有效凭证投影进入报表） */
    private void postAndApply(LocalDate date, List<EntryLineDraft> lines) {
        VoucherDraft draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL, date,
                "余额表夹具 " + uuid(), null, null, null, ruleReleaseId(), null, null, OPERATOR, lines);
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
    }

    /** l3a1 与贷方对侧 l3b 在两个期间各发生一笔（l3a1: 1 月 100、2 月 50） */
    private Chain seedTwoPeriods() {
        Chain c = chain();
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "100.00"),
                balanceLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(FEB_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "50.00"),
                balanceLine(l3b, Direction.CREDIT, "50.00")));
        return c;
    }

    private long l2IdOf(Chain c) {
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l2Code());
    }

    // ------------------------------------------------------------- 请求与解析辅助

    /** 执行导出请求（StreamingResponseBody 异步），返回响应字节 */
    private byte[] exportFile(String url) throws Exception {
        MvcResult async = mockMvc.perform(get(url))
                .andExpect(request().asyncStarted())
                .andReturn();
        return mockMvc.perform(asyncDispatch(async))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
    }

    /** 解析 xlsx 为行字符串矩阵（DataFormatter 按显示格式取值：金额两位小数） */
    private List<List<String>> readSheet(byte[] bytes) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = workbook.getSheetAt(0);
            List<List<String>> rows = new ArrayList<>();
            for (Row row : sheet) {
                List<String> values = new ArrayList<>();
                for (int i = 0; i < row.getLastCellNum(); i++) {
                    values.add(formatter.formatCellValue(row.getCell(i)).trim());
                }
                rows.add(values);
            }
            return rows;
        }
    }

    /** 取在线 JSON 全部行（与导出同条件的分页端点，pageSize=200 单页取尽） */
    private JsonNode onlineRows(String query) throws Exception {
        String body = mockMvc.perform(get("/api/v1/reports/subject-balances" + query))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("list");
    }

    /** 方向字典中文文案（与页面 DIRECTION_LABEL 逐字一致） */
    private static String label(String direction) {
        return switch (direction) {
            case "DEBIT" -> "借";
            case "CREDIT" -> "贷";
            default -> "平";
        };
    }

    /** 科目单元格：「编码 名称」（与服务层 subjectCell 一致；无编码为空字符串） */
    private static String subjectCell(JsonNode row, String codeField, String nameField) {
        JsonNode code = row.get(codeField);
        if (code == null || code.isNull()) {
            return "";
        }
        String name = row.get(nameField).asText();
        return name.isEmpty() ? code.asText() : code.asText() + " " + name;
    }

    /** 逐行逐列断言：导出行集 = 在线 JSON 行集（方向列中文文案、金额两位小数） */
    private void assertSheetEqualsOnline(List<List<String>> sheet, JsonNode rows) {
        assertThat(sheet).hasSize(rows.size() + 1);
        for (int i = 0; i < rows.size(); i++) {
            JsonNode row = rows.get(i);
            int level = row.get("level").asInt();
            assertThat(sheet.get(i + 1)).containsExactly(
                    row.get("period").asText(),
                    subjectCell(row, "rootCode", "rootName"),
                    level == 2 ? subjectCell(row, "subjectCode", "subjectName")
                            : subjectCell(row, "parentCode", "parentName"),
                    level == 3 ? subjectCell(row, "subjectCode", "subjectName") : "",
                    row.get("currency").asText(),
                    label(row.get("openingDirection").asText()),
                    row.get("openingAmount").asText(),
                    row.get("debitAmount").asText(),
                    row.get("creditAmount").asText(),
                    label(row.get("closingDirection").asText()),
                    row.get("closingAmount").asText());
        }
    }

    // ------------------------------------------------------------- 行集一致（level × 维度）

    @Test
    void 月维度三级行导出与在线JSON全部行一致() throws Exception {
        Chain c = seedTwoPeriods();
        String query = "?dimension=MONTH&from=2099-01&to=2099-02&level=3&subjectCode=" + c.l1Code();

        List<List<String>> sheet = readSheet(exportFile("/api/v1/reports/subject-balances/export" + query));
        JsonNode rows = onlineRows(query + "&pageSize=200");

        // 表头 = 页面列
        assertThat(sheet.get(0)).containsExactly("会计期间", "一级科目", "二级科目", "三级科目", "币种",
                "期初余额方向", "期初余额", "借方发生", "贷方发生", "期末余额方向", "期末余额");
        // l3a1（借方）与 l3b（贷方对侧）两个科目 × 两个期间 = 4 行，方向列按借/贷中文文案比较
        assertThat(rows.size()).isEqualTo(4);
        assertSheetEqualsOnline(sheet, rows);
    }

    @Test
    void 日维度导出与在线JSON全部行一致() throws Exception {
        Chain c = seedTwoPeriods();
        String query = "?dimension=DAY&from=2099-01-14&to=2099-01-16&level=3&subjectCode=" + c.l1Code();

        List<List<String>> sheet = readSheet(exportFile("/api/v1/reports/subject-balances/export" + query));
        JsonNode rows = onlineRows(query + "&pageSize=200");

        // 15 日有发生、16 日零发生但余额非零仍出行（14 日全零不出行）→ l3a1 与 l3b 各 2 行
        assertThat(rows.size()).isEqualTo(4);
        assertSheetEqualsOnline(sheet, rows);
    }

    @Test
    void 一级与二级级别导出与在线JSON全部行一致() throws Exception {
        Chain c = seedTwoPeriods();
        String query1 = "?dimension=MONTH&from=2099-01&to=2099-02&level=1&subjectCode=" + c.l1Code();
        List<List<String>> sheet1 = readSheet(exportFile("/api/v1/reports/subject-balances/export" + query1));
        JsonNode rows1 = onlineRows(query1 + "&pageSize=200");
        // 一级行 = 科目 × 期间：链 l1 在两个期间各有余额 → 2 行
        assertThat(rows1.size()).isEqualTo(2);
        assertSheetEqualsOnline(sheet1, rows1);
        // 一级行：三级科目列为空
        assertThat(sheet1.get(1).get(3)).isEmpty();
        assertThat(sheet1.get(2).get(3)).isEmpty();

        String query2 = "?dimension=MONTH&from=2099-01&to=2099-02&level=2&subjectCode=" + c.l2Code();
        List<List<String>> sheet2 = readSheet(exportFile("/api/v1/reports/subject-balances/export" + query2));
        JsonNode rows2 = onlineRows(query2 + "&pageSize=200");
        assertThat(rows2.size()).isEqualTo(2);
        assertSheetEqualsOnline(sheet2, rows2);
        // 二级行：二级科目列 = 本身，三级科目列为空
        assertThat(sheet2.get(1).get(2)).isEqualTo(c.l2Code() + " 余额表科目");
        assertThat(sheet2.get(2).get(2)).isEqualTo(c.l2Code() + " 余额表科目");
        assertThat(sheet2.get(1).get(3)).isEmpty();
    }

    // ------------------------------------------------------------- 响应头与空结果

    @Test
    void 导出响应头与空结果只有表头() throws Exception {
        MvcResult async = mockMvc.perform(get("/api/v1/reports/subject-balances/export"
                        + "?dimension=MONTH&from=2099-03&to=2099-03&level=3&subjectCode=RB-NO-SUCH"))
                .andExpect(request().asyncStarted())
                .andReturn();
        MvcResult mvc = mockMvc.perform(asyncDispatch(async))
                .andExpect(status().isOk())
                .andReturn();
        // Content-Disposition（RFC 5987 filename*）：文件名含报表名与解析后期间
        assertThat(mvc.getResponse().getHeader("Content-Disposition"))
                .startsWith("attachment; filename*=UTF-8''")
                .contains(URLEncoder.encode("科目余额表_2099-03_2099-03.xlsx", StandardCharsets.UTF_8));
        assertThat(mvc.getResponse().getContentType()).contains(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        // 空结果：只有表头
        assertThat(readSheet(mvc.getResponse().getContentAsByteArray())).hasSize(1);
    }

    // ------------------------------------------------------------- 超限与公式前缀转义

    @Test
    void 导出超限返回422统一错误体() throws Exception {
        Chain c = chain();
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        // 上限调低为 5：l3a1 与 l3b 各三个期间 = 6 行 > 5
        postAndApply(DEC_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "10.00"),
                balanceLine(l3b, Direction.CREDIT, "10.00")));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "100.00"),
                balanceLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(FEB_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "50.00"),
                balanceLine(l3b, Direction.CREDIT, "50.00")));

        mockMvc.perform(get("/api/v1/reports/subject-balances/export"
                        + "?dimension=MONTH&from=2098-12&to=2099-02&level=3&subjectCode=" + c.l1Code()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REPORT_EXPORT_TOO_LARGE"))
                .andExpect(jsonPath("$.details.total").value(6))
                .andExpect(jsonPath("$.details.maxRows").value(5));
    }

    @Test
    void 公式前缀转义对科目列生效() throws Exception {
        // 科目编码以「-」开头的一级链（分录须挂末级三级科目，经子树汇总到一级行）：
        // 一级科目单元格命中公式前缀，须 quote-prefix 转义（值原样保留）
        String escCode = "-RB" + uuid();
        long l1 = insertSubject(escCode, 1, null);
        long l2 = insertSubject(escCode + "1", 2, l1);
        long l3a = insertSubject(escCode + "11", 3, l2);
        Chain credit = chain();
        long l3b = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, credit.l3a1Code());
        postAndApply(JAN_DATE, List.of(balanceLine(l3a, Direction.DEBIT, "100.00"),
                balanceLine(l3b, Direction.CREDIT, "100.00")));

        byte[] bytes = exportFile("/api/v1/reports/subject-balances/export"
                + "?dimension=MONTH&from=2099-01&to=2099-01&level=1");
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = workbook.getSheetAt(0);
            boolean escaped = false;
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                // 一级科目列（第 2 列，0 起）：值原样保留 + quote-prefix 样式（Excel 按文本展示不执行公式）
                if (row.getCell(1).getStringCellValue().startsWith(escCode)) {
                    assertThat(row.getCell(1).getCellStyle().getQuotePrefixed()).isTrue();
                    escaped = true;
                }
            }
            assertThat(escaped).isTrue();
        }
    }
}
