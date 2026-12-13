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
 * 科目明细账勾稽集成测试（工单 05，S1 HTTP 边界 + S3 posting 写服务夹具种数，规格「报表勾稽」）：
 * 明细账行 = 余额表同科目同月三级行（逐行逐列勾稽）；分录明细行合计 = 明细账该月发生额（借贷分开）；
 * 未复核/已回滚凭证不出现；月范围上限与颠倒 400；导出 xlsx 行集 = 在线 JSON 全部行。
 */
@AutoConfigureMockMvc(addFilters = false)
class SubjectLedgerReportIT extends AbstractPostingIT {

    /** 专用测试期间（远离业务期间，2098-12～2099-02 三个月） */
    private static final LocalDate DEC_DATE = LocalDate.of(2098, 12, 15);
    private static final LocalDate JAN_DATE = LocalDate.of(2099, 1, 15);
    private static final LocalDate JAN_DATE_2 = LocalDate.of(2099, 1, 20);
    private static final LocalDate FEB_DATE = LocalDate.of(2099, 2, 10);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;

    private final ObjectMapper json = new ObjectMapper();
    private final DataFormatter formatter = new DataFormatter();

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
                VALUES (?, '明细账科目', ?, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN', ?)
                """, code, level, parentId);
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, code);
    }

    private long subjectIdOf(String code) {
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, code);
    }

    // ------------------------------------------------------------- 凭证夹具（S3 posting 写服务 + 投影）

    private EntryLineDraft ledgerLine(long subjectId, Direction direction, String amount, String currency) {
        return new EntryLineDraft(subjectId, "RB-SNAP", "明细账科目", direction,
                new BigDecimal(amount), currency, targetRecordId(), ruleReleaseId(), null);
    }

    private EntryLineDraft ledgerLine(long subjectId, Direction direction, String amount) {
        return ledgerLine(subjectId, direction, amount, "CNY");
    }

    /** 系统凭证（NORMAL）落库并投影（数据只经 subject_daily_activity 有效凭证投影进入报表） */
    private long postAndApply(LocalDate date, List<EntryLineDraft> lines) {
        VoucherDraft draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL, date,
                "明细账夹具 " + uuid(), null, null, null, ruleReleaseId(), null, null, OPERATOR, lines);
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
        return voucherId;
    }

    /** 手工凭证：PENDING + INACTIVE，不投影（未复核不得进入有效账表，红线 2） */
    private long postUnreviewedManual(long subjectId, LocalDate date) {
        VoucherDraft draft = new VoucherDraft(SourceType.MANUAL, VoucherFamily.MAN, EntryKind.NORMAL, date,
                "未复核手工 " + uuid(), null, null, null, null, null, null, OPERATOR,
                List.of(ledgerLine(subjectId, Direction.DEBIT, "999.00"),
                        ledgerLine(subjectId, Direction.CREDIT, "999.00")));
        return postingService.post(draft).voucherId();
    }

    // ------------------------------------------------------------- 请求与解析辅助

    /** 在线分页 JSON 全部行（pageSize=200 单页取尽） */
    private JsonNode onlineRows(String path, String query) throws Exception {
        String body = mockMvc.perform(get(path + query))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("list");
    }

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

    // ------------------------------------------------------------- 勾稽：明细账 = 余额表三级行

    @Test
    void 明细账行与余额表同科目同月三级行逐行勾稽() throws Exception {
        Chain c = chain();
        long l3a1 = subjectIdOf(c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, subjectIdOf(c.l2Code()));
        // 2098-12 晚到期初 + 2099-01/02 两个月发生（月范围 ≤12 个连续月内跨三月）
        postAndApply(DEC_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "80.00"), ledgerLine(l3b, Direction.CREDIT, "80.00")));
        postAndApply(JAN_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "100.00"), ledgerLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(FEB_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "50.00"), ledgerLine(l3b, Direction.CREDIT, "50.00")));

        String query = "?monthFrom=2098-12&monthTo=2099-02&subjectCode=" + c.l1Code() + "&pageSize=200";
        JsonNode ledgerRows = onlineRows("/api/v1/reports/subject-ledger", query);
        JsonNode balanceRows = onlineRows("/api/v1/reports/subject-balances",
                "?dimension=MONTH&from=2098-12&to=2099-02&level=3&subjectCode=" + c.l1Code() + "&pageSize=200");

        // 两张账表同一科目集合、同一行数（l3a1 与 l3b 各三个月 = 6 行）
        assertThat(ledgerRows.size()).isEqualTo(6);
        assertThat(balanceRows.size()).isEqualTo(ledgerRows.size());
        List<JsonNode> balanceList = new ArrayList<>();
        balanceRows.forEach(balanceList::add);
        for (int i = 0; i < ledgerRows.size(); i++) {
            JsonNode ledger = ledgerRows.get(i);
            JsonNode balance = balanceList.stream()
                    .filter(b -> b.get("subjectId").asLong() == ledger.get("subjectId").asLong()
                            && b.get("period").asText().equals(ledger.get("period").asText())
                            && b.get("currency").asText().equals(ledger.get("currency").asText()))
                    .findFirst().orElseThrow(() -> new AssertionError("余额表缺少对应行：" + ledger));
            // 勾稽：期初（方向 + 绝对值）、借/贷发生、期末逐列相等；归属一/二级一致
            assertThat(ledger.get("openingDirection").asText()).isEqualTo(balance.get("openingDirection").asText());
            assertThat(new BigDecimal(ledger.get("openingAmount").asText()))
                    .isEqualByComparingTo(new BigDecimal(balance.get("openingAmount").asText()));
            assertThat(new BigDecimal(ledger.get("debitAmount").asText()))
                    .isEqualByComparingTo(new BigDecimal(balance.get("debitAmount").asText()));
            assertThat(new BigDecimal(ledger.get("creditAmount").asText()))
                    .isEqualByComparingTo(new BigDecimal(balance.get("creditAmount").asText()));
            assertThat(ledger.get("closingDirection").asText()).isEqualTo(balance.get("closingDirection").asText());
            assertThat(new BigDecimal(ledger.get("closingAmount").asText()))
                    .isEqualByComparingTo(new BigDecimal(balance.get("closingAmount").asText()));
            assertThat(ledger.get("rootCode").asText()).isEqualTo(balance.get("rootCode").asText());
            assertThat(ledger.get("parentCode").asText()).isEqualTo(balance.get("parentCode").asText());
        }

        // 晚到历史数据进期初：2099-01 期初借 80、期末借 180；排序 = 科目编码、期间
        List<JsonNode> ledgerList = new ArrayList<>();
        ledgerRows.forEach(ledgerList::add);
        JsonNode jan = ledgerList.stream()
                .filter(r -> r.get("subjectCode").asText().equals(c.l3a1Code())
                        && r.get("period").asText().equals("2099-01"))
                .findFirst().orElseThrow();
        assertThat(jan.get("openingDirection").asText()).isEqualTo("DEBIT");
        assertThat(new BigDecimal(jan.get("openingAmount").asText())).isEqualByComparingTo("80.00");
        assertThat(new BigDecimal(jan.get("debitAmount").asText())).isEqualByComparingTo("100.00");
        assertThat(new BigDecimal(jan.get("closingAmount").asText())).isEqualByComparingTo("180.00");
        List<String> periods = new ArrayList<>();
        ledgerRows.forEach(r -> periods.add(r.get("period").asText()));
        assertThat(periods).containsExactly("2098-12", "2099-01", "2099-02", "2098-12", "2099-01", "2099-02");
    }

    // ------------------------------------------------------------- 分录明细：合计勾稽与穿透字段

    @Test
    void 分录明细行合计等于明细账该月发生额_借贷分开() throws Exception {
        Chain c = chain();
        long l3a1 = subjectIdOf(c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, subjectIdOf(c.l2Code()));
        // 同月三笔：15 日借 100 + 30、20 日借 30；另一科目贷方对侧
        postAndApply(JAN_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "100.00"), ledgerLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(JAN_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "30.00"), ledgerLine(l3b, Direction.CREDIT, "30.00")));
        postAndApply(JAN_DATE_2, List.of(ledgerLine(l3a1, Direction.DEBIT, "30.00"), ledgerLine(l3b, Direction.CREDIT, "30.00")));

        JsonNode entries = onlineRows("/api/v1/reports/subject-ledger/entries",
                "?subjectCode=" + c.l3a1Code() + "&month=2099-01&pageSize=200");
        assertThat(entries.size()).isEqualTo(3);
        // 借贷分开合计 = 明细账行发生额
        BigDecimal debitSum = BigDecimal.ZERO;
        BigDecimal creditSum = BigDecimal.ZERO;
        for (JsonNode e : entries) {
            BigDecimal amount = new BigDecimal(e.get("amount").asText());
            if (e.get("direction").asText().equals("DEBIT")) {
                debitSum = debitSum.add(amount);
            } else {
                creditSum = creditSum.add(amount);
            }
            // 穿透字段齐备：会计日期、凭证号、摘要、币种、voucherId
            assertThat(e.get("accountingDate").asText()).startsWith("2099-01-");
            assertThat(e.get("voucherNo").asText()).isNotBlank();
            assertThat(e.get("summary").asText()).isNotBlank();
            assertThat(e.get("currency").asText()).isEqualTo("CNY");
            assertThat(e.get("voucherId").asLong()).isPositive();
        }
        assertThat(debitSum).isEqualByComparingTo("160.00");
        assertThat(creditSum).isEqualByComparingTo("0");

        JsonNode ledgerJan = onlineRows("/api/v1/reports/subject-ledger",
                "?monthFrom=2099-01&monthTo=2099-01&subjectCode=" + c.l3a1Code()).get(0);
        assertThat(new BigDecimal(ledgerJan.get("debitAmount").asText())).isEqualByComparingTo(debitSum);
        assertThat(new BigDecimal(ledgerJan.get("creditAmount").asText())).isEqualByComparingTo(creditSum);

        // 排序：会计日期、凭证号（15 日两笔在前、20 日在后）
        List<String> dates = new ArrayList<>();
        entries.forEach(e -> dates.add(e.get("accountingDate").asText()));
        assertThat(dates).isSorted();
        assertThat(dates).containsExactly("2099-01-15", "2099-01-15", "2099-01-20");
    }

    @Test
    void 未复核与已回滚凭证不进入分录明细_币种过滤生效() throws Exception {
        Chain c = chain();
        long l3a1 = subjectIdOf(c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, subjectIdOf(c.l2Code()));
        postAndApply(JAN_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "100.00"), ledgerLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(JAN_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "50.00", "USD"), ledgerLine(l3b, Direction.CREDIT, "50.00", "USD")));

        // 未复核手工凭证（PENDING + INACTIVE，无投影、effective_status 非 EFFECTIVE）
        postUnreviewedManual(l3a1, JAN_DATE);
        // 已回滚凭证：EFFECTIVE 落库投影后置 ROLLED_BACK 并反向冲减
        long rolledBack = postAndApply(JAN_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "700.00"), ledgerLine(l3b, Direction.CREDIT, "700.00")));
        jdbc.update("UPDATE voucher SET effective_status = 'ROLLED_BACK' WHERE id = ?", rolledBack);
        projectionService.reverse(rolledBack, Map.of("AMT", "700.00"));

        // 分录只出现有效凭证行：CNY 1 笔 + USD 1 笔（999 与 700 均不可见）
        JsonNode entries = onlineRows("/api/v1/reports/subject-ledger/entries",
                "?subjectCode=" + c.l3a1Code() + "&month=2099-01&pageSize=200");
        List<JsonNode> entryList = new ArrayList<>();
        entries.forEach(entryList::add);
        assertThat(entryList.size()).isEqualTo(2);
        assertThat(entryList).extracting(e -> e.get("amount").asText())
                .containsExactlyInAnyOrder("100.00", "50.00");

        // 币种过滤
        JsonNode usd = onlineRows("/api/v1/reports/subject-ledger/entries",
                "?subjectCode=" + c.l3a1Code() + "&month=2099-01&currency=USD&pageSize=200");
        assertThat(usd.size()).isEqualTo(1);
        assertThat(usd.get(0).get("amount").asText()).isEqualTo("50.00");

        // 汇总行同样不受未复核/已回滚影响：CNY 借 100、USD 借 50
        JsonNode ledgerRows = onlineRows("/api/v1/reports/subject-ledger",
                "?monthFrom=2099-01&monthTo=2099-01&subjectCode=" + c.l3a1Code() + "&pageSize=200");
        assertThat(ledgerRows.size()).isEqualTo(2);
    }

    // ------------------------------------------------------------- 分录明细分页

    @Test
    void 分录明细分页_服务端total与行集一致() throws Exception {
        Chain c = chain();
        long l3a1 = subjectIdOf(c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, subjectIdOf(c.l2Code()));
        postAndApply(JAN_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "100.00"), ledgerLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(JAN_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "30.00"), ledgerLine(l3b, Direction.CREDIT, "30.00")));
        postAndApply(JAN_DATE_2, List.of(ledgerLine(l3a1, Direction.DEBIT, "30.00"), ledgerLine(l3b, Direction.CREDIT, "30.00")));

        JsonNode page1 = onlineRows("/api/v1/reports/subject-ledger/entries",
                "?subjectCode=" + c.l3a1Code() + "&month=2099-01&page=1&pageSize=2");
        assertThat(page1.size()).isEqualTo(2);
        assertThat(page1.get(0).get("accountingDate").asText()).isEqualTo("2099-01-15");

        // total 经分页响应包裹校验
        String body = mockMvc.perform(get("/api/v1/reports/subject-ledger/entries")
                        .param("subjectCode", c.l3a1Code()).param("month", "2099-01")
                        .param("page", "2").param("pageSize", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.pageSize").value(2))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(body).get("list").size()).isEqualTo(1);
    }

    // ------------------------------------------------------------- 参数校验

    @Test
    void 分录明细与汇总行参数校验拒绝() throws Exception {
        // 分录明细：科目编码缺失
        mockMvc.perform(get("/api/v1/reports/subject-ledger/entries").param("month", "2099-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_SUBJECT_CODE_REQUIRED"));
        // 分录明细：月份缺失 / 非法
        mockMvc.perform(get("/api/v1/reports/subject-ledger/entries").param("subjectCode", "1002.01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_MONTH_REQUIRED"));
        mockMvc.perform(get("/api/v1/reports/subject-ledger/entries")
                        .param("subjectCode", "1002.01").param("month", "209901"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_MONTH_INVALID"));
        // 分页非法
        mockMvc.perform(get("/api/v1/reports/subject-ledger/entries")
                        .param("subjectCode", "1002.01").param("month", "2099-01").param("pageSize", "201"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_PAGE_INVALID"));

        // 汇总行：颠倒（同一实现，与余额表同错误码）
        mockMvc.perform(get("/api/v1/reports/subject-ledger")
                        .param("monthFrom", "2099-02").param("monthTo", "2099-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_REVERSED"));
        // 汇总行：>12 个连续月
        mockMvc.perform(get("/api/v1/reports/subject-ledger")
                        .param("monthFrom", "2099-01").param("monthTo", "2100-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_TOO_WIDE"));
        // 汇总行：月份格式非法（两端均提供，仅格式非法）
        mockMvc.perform(get("/api/v1/reports/subject-ledger")
                        .param("monthFrom", "209901").param("monthTo", "2099-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_MONTH_INVALID"));
        // 汇总行：期间必填（复用余额表同一校验，B 端第五轮 Q14 删除缺省填当月分支）
        mockMvc.perform(get("/api/v1/reports/subject-ledger"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_QUERY_PERIOD_REQUIRED"));
        mockMvc.perform(get("/api/v1/reports/subject-ledger").param("monthFrom", "2099-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_QUERY_PERIOD_REQUIRED"));
        // 恰好 12 个连续月不拒绝
        mockMvc.perform(get("/api/v1/reports/subject-ledger")
                        .param("monthFrom", "2099-01").param("monthTo", "2099-12"))
                .andExpect(status().isOk());
    }

    // ------------------------------------------------------------- 导出

    @Test
    void 导出行集与在线JSON全部行一致_响应头含期间() throws Exception {
        Chain c = chain();
        long l3a1 = subjectIdOf(c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, subjectIdOf(c.l2Code()));
        postAndApply(JAN_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "100.00"), ledgerLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(FEB_DATE, List.of(ledgerLine(l3a1, Direction.DEBIT, "50.00"), ledgerLine(l3b, Direction.CREDIT, "50.00")));

        String query = "?monthFrom=2099-01&monthTo=2099-02&subjectCode=" + c.l1Code();
        byte[] bytes = exportFile("/api/v1/reports/subject-ledger/export" + query);
        List<List<String>> sheet = readSheet(bytes);
        JsonNode rows = onlineRows("/api/v1/reports/subject-ledger", query + "&pageSize=200");

        // 表头 = 页面列
        assertThat(sheet.get(0)).containsExactly("会计期间", "一级科目", "二级科目", "三级科目", "币种",
                "期初余额方向", "期初余额", "借方发生", "贷方发生", "期末余额方向", "期末余额");
        // l3a1 与 l3b 两个科目 × 两个期间 = 4 行，方向列按借/贷中文文案逐行逐列比较
        assertThat(rows.size()).isEqualTo(4);
        assertThat(sheet).hasSize(rows.size() + 1);
        for (int i = 0; i < rows.size(); i++) {
            JsonNode row = rows.get(i);
            assertThat(sheet.get(i + 1)).containsExactly(
                    row.get("period").asText(),
                    subjectCell(row, "rootCode", "rootName"),
                    subjectCell(row, "parentCode", "parentName"),
                    subjectCell(row, "subjectCode", "subjectName"),
                    row.get("currency").asText(),
                    label(row.get("openingDirection").asText()),
                    row.get("openingAmount").asText(),
                    row.get("debitAmount").asText(),
                    row.get("creditAmount").asText(),
                    label(row.get("closingDirection").asText()),
                    row.get("closingAmount").asText());
        }

        // Content-Disposition（RFC 5987 filename*）：文件名含报表名与解析后期间
        MvcResult async = mockMvc.perform(get("/api/v1/reports/subject-ledger/export" + query))
                .andExpect(request().asyncStarted())
                .andReturn();
        MvcResult mvc = mockMvc.perform(asyncDispatch(async))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(mvc.getResponse().getHeader("Content-Disposition"))
                .startsWith("attachment; filename*=UTF-8''")
                .contains(URLEncoder.encode("科目明细账_2099-01_2099-02.xlsx", StandardCharsets.UTF_8));
    }

    @Test
    void 导出范围越界返回400统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/reports/subject-ledger/export")
                        .param("monthFrom", "2099-01").param("monthTo", "2100-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_RANGE_TOO_WIDE"))
                .andExpect(jsonPath("$.message").isString());
    }
}
