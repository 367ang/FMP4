package com.fmp.accounting.posting.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryKind;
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
 * 凭证导出端点集成测试（P5-06；§10.3 统一导出，S1 HTTP 边界）：
 * 列表/分录导出与同条件在线 JSON 行集逐行相等、超限 422 统一错误体、
 * Content-Disposition（RFC 5987 filename*）、空结果只有表头、公式前缀转义。
 * 行数上限经 @DynamicPropertySource 调低为 5 以覆盖 422；批大小调低为 2 以覆盖
 * keyset 跨批迭代（导出行集仍与在线 JSON 逐行相等）。
 * 枚举列断言为 StatusTag 字典中文文案（后端经领域枚举 label() 输出）。
 */
@AutoConfigureMockMvc(addFilters = false)
class VoucherExportIT extends AbstractPostingIT {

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
        r.add("fmp.export.batch-size", () -> "2");
    }

    /** 状态字典中文文案（与 web/src/components/StatusTag/statusDictionary.ts 逐字一致） */
    private static String label(String kind, String code) {
        return switch (kind + ":" + code) {
            case "source:SYSTEM" -> "系统凭证";
            case "source:MANUAL" -> "手工凭证";
            case "kind:NORMAL" -> "普通";
            case "kind:REVERSAL" -> "红冲凭证";
            case "review:NOT_REQUIRED" -> "无需复核";
            case "review:PENDING" -> "待复核";
            case "review:APPROVED" -> "已复核";
            case "review:REJECTED" -> "已驳回";
            case "effective:INACTIVE" -> "未生效";
            case "effective:EFFECTIVE" -> "已生效";
            case "reversal:NONE" -> "—";
            case "reversal:REVERSED" -> "已红冲";
            default -> code;
        };
    }

    private LocalDate date(int day) {
        return LocalDate.of(2099, 1, day);
    }

    private long postVoucher(int day) {
        long voucherId = postingService.post(systemDraft(date(day))).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
        return voucherId;
    }

    private long postManualVoucher(int day, String summary) {
        long subjectId = subjectId();
        return postingService.post(new VoucherDraft(SourceType.MANUAL, VoucherFamily.MAN, EntryKind.NORMAL,
                date(day), summary, null, null, null, null, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "100.00"),
                        line(subjectId, Direction.CREDIT, "100.00")))).voucherId();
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

    /** 解析 xlsx 为行字符串矩阵（DataFormatter 按显示格式取值：金额两位小数、日期 yyyy-MM-dd） */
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

    /** 取在线 JSON 行集（与导出同条件的 GET /api/v1/vouchers） */
    private JsonNode onlineVoucherRows(String query) throws Exception {
        String body = mockMvc.perform(get("/api/v1/vouchers" + query))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("list");
    }

    // ------------------------------------------------------------- 列表导出

    @Test
    void 列表导出行集与在线JSON一致() throws Exception {
        // 批大小=2：种 5 张凭证迫使 keyset 循环跨 3 批执行
        for (int day : new int[]{3, 5, 7, 9, 11}) {
            postVoucher(day);
        }
        String query = "?dateFrom=2099-01-01&dateTo=2099-01-20";

        byte[] bytes = exportFile("/api/v1/vouchers/export" + query);
        List<List<String>> sheet = readSheet(bytes);
        JsonNode rows = onlineVoucherRows(query);

        // 表头 = 页面列
        assertThat(sheet.get(0)).containsExactly("凭证号", "会计日期", "来源", "种类",
                "复核状态", "生效状态", "冲销状态", "摘要");
        // 行集逐行相等（JSON 行键 → 列顺序：voucher_no/accounting_date/来源/种类/复核状态/
        // 生效状态/冲销状态/summary；枚举列为字典中文文案）
        assertThat(sheet).hasSize(rows.size() + 1);
        for (int i = 0; i < rows.size(); i++) {
            JsonNode row = rows.get(i);
            assertThat(sheet.get(i + 1)).containsExactly(
                    row.get("voucher_no").asText(),
                    row.get("accounting_date").asText(),
                    label("source", row.get("source_type").asText()),
                    label("kind", row.get("entry_kind").asText()),
                    label("review", row.get("review_status").asText()),
                    label("effective", row.get("effective_status").asText()),
                    label("reversal", row.get("reversal_status").asText()),
                    row.get("summary").asText());
        }
    }

    @Test
    void 列表导出筛选参数与在线一致且跨度守卫生效() throws Exception {
        postVoucher(5);
        // sourceType 过滤与在线一致：导出仅手工凭证
        long manualId = postManualVoucher(15, "手工导出");
        String query = "?dateFrom=2099-01-01&dateTo=2099-01-20&sourceType=MANUAL";
        byte[] bytes = exportFile("/api/v1/vouchers/export" + query);
        List<List<String>> sheet = readSheet(bytes);
        JsonNode rows = onlineVoucherRows(query);
        assertThat(sheet).hasSize(rows.size() + 1);
        assertThat(rows.size()).isEqualTo(1);
        assertThat(sheet.get(1).get(0)).isEqualTo(rows.get(0).get("voucher_no").asText());
        assertThat(manualId).isNotNull();

        // 跨度守卫与在线一致（32 天 → 400 POST_QUERY_SPAN_TOO_LARGE）
        mockMvc.perform(get("/api/v1/vouchers/export?dateFrom=2099-01-01&dateTo=2099-02-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POST_QUERY_SPAN_TOO_LARGE"));
    }

    @Test
    void 列表导出响应头与空结果只有表头() throws Exception {
        var response = mockMvc.perform(get("/api/v1/vouchers/export?dateFrom=2099-02-01&dateTo=2099-02-20"))
                .andExpect(request().asyncStarted())
                .andReturn();
        var mvc = mockMvc.perform(asyncDispatch(response)).andExpect(status().isOk()).andReturn();
        // Content-Disposition（RFC 5987 filename*）与 xlsx Content-Type
        assertThat(mvc.getResponse().getHeader("Content-Disposition"))
                .startsWith("attachment; filename*=UTF-8''")
                .contains(java.net.URLEncoder.encode("凭证列表导出.xlsx", java.nio.charset.StandardCharsets.UTF_8));
        assertThat(mvc.getResponse().getContentType()).contains(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        // 空结果：只有表头
        assertThat(readSheet(mvc.getResponse().getContentAsByteArray())).hasSize(1);
    }

    @Test
    void 列表导出超限返回422统一错误体() throws Exception {
        // 上限调低为 5：种 6 张凭证触发 422
        for (int day : new int[]{3, 4, 5, 6, 8, 9}) {
            postVoucher(day);
        }
        mockMvc.perform(get("/api/v1/vouchers/export?dateFrom=2099-01-01&dateTo=2099-01-20"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("POST_EXPORT_TOO_LARGE"))
                .andExpect(jsonPath("$.details.total").value(6))
                .andExpect(jsonPath("$.details.maxRows").value(5));
    }

    @Test
    void 列表导出文本列公式前缀转义() throws Exception {
        postManualVoucher(15, "=1+1");
        byte[] bytes = exportFile("/api/v1/vouchers/export?dateFrom=2099-01-01&dateTo=2099-01-20");
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = workbook.getSheetAt(0);
            Row dataRow = sheet.getRow(1);
            // 摘要列（第 8 列，0 起）：值原样保留 + quote-prefix 样式（Excel 按文本展示不执行公式）
            assertThat(dataRow.getCell(7).getStringCellValue()).isEqualTo("=1+1");
            assertThat(dataRow.getCell(7).getCellStyle().getQuotePrefixed()).isTrue();
        }
    }

    // ------------------------------------------------------------- 分录导出

    @Test
    void 分录导出行集与在线分录JSON一致() throws Exception {
        long voucherId = postVoucher(5);
        byte[] bytes = exportFile("/api/v1/vouchers/" + voucherId + "/entries/export");
        List<List<String>> sheet = readSheet(bytes);

        String entriesJson = mockMvc.perform(get("/api/v1/vouchers/" + voucherId + "/entries"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode entries = json.readTree(entriesJson);

        assertThat(sheet.get(0)).containsExactly("行号", "科目编码", "科目名称", "方向", "金额", "币种");
        assertThat(sheet).hasSize(entries.size() + 1);
        for (int i = 0; i < entries.size(); i++) {
            JsonNode entry = entries.get(i);
            List<String> row = sheet.get(i + 1);
            assertThat(row.get(0)).isEqualTo(String.valueOf(entry.get("lineNo").asInt()));
            assertThat(row.get(1)).isEqualTo(entry.get("subjectCode").asText());
            assertThat(row.get(2)).isEqualTo(entry.get("subjectName").asText());
            // 方向列输出字典中文文案（借/贷）
            assertThat(row.get(3)).isEqualTo("DEBIT".equals(entry.get("direction").asText()) ? "借" : "贷");
            // 金额按两位小数比较（xlsx 数值单元格与十进制字符串）
            assertThat(new BigDecimal(row.get(4))).isEqualByComparingTo(
                    new BigDecimal(entry.get("amount").asText()).setScale(2));
            assertThat(row.get(5)).isEqualTo(entry.get("currency").asText());
        }
    }

    @Test
    void 分录导出凭证不存在返回404统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/vouchers/999999/entries/export"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POST_VOUCHER_NOT_FOUND"));
    }
}
