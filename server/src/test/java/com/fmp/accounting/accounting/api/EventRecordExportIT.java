package com.fmp.accounting.accounting.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 事件账务导出端点集成测试（P5-06；§10.3 统一导出，S1 HTTP 边界）：
 * 导出与同条件在线 JSON 行集逐行相等（含状态/bizNo 筛选与跨度守卫一致）、
 * 超限 422 统一错误体、Content-Disposition（RFC 5987 filename*）、
 * 空结果只有表头、remark 文本列公式前缀转义。
 * 行数上限经 @DynamicPropertySource 调低为 5 以覆盖 422；批大小调低为 2 以覆盖
 * keyset 跨批迭代（导出行集仍与在线 JSON 逐行相等）。
 * 状态列断言为 StatusTag 字典中文文案（后端经模块内状态标签映射输出）。
 */
@AutoConfigureMockMvc(addFilters = false)
class EventRecordExportIT extends AbstractPostingIT {

    private static final long EVENT_ID = 995002L;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();
    private final DataFormatter formatter = new DataFormatter();

    @DynamicPropertySource
    static void exportProps(DynamicPropertyRegistry r) {
        r.add("fmp.export.max-rows", () -> "5");
        r.add("fmp.export.batch-size", () -> "2");
    }

    /** 状态字典中文文案（与 web/src/components/StatusTag/statusDictionary.ts 逐字一致） */
    private static String statusLabel(String code) {
        return switch (code) {
            case "NEW" -> "待生成";
            case "NO_POSTING" -> "无需记账";
            case "GENERATED" -> "已记账";
            case "GENERATED_ERROR" -> "生成失败";
            case "REV_GENERATED" -> "已红冲";
            case "NONE" -> "—";
            case "REVERSED" -> "已红冲";
            default -> code;
        };
    }

    @BeforeEach
    void cleanAndSeed() {
        jdbc.update("DELETE FROM target_record_history");
        jdbc.update("DELETE FROM tgt_pay_order");
        jdbc.update("DELETE FROM tgt_pay_order_cancel");
        jdbc.update("DELETE FROM target_record WHERE target_type IN ('PAY_ORDER', 'PAY_ORDER_CANCEL')");
        // 事件最新冻结快照（dependency.eventSource.targetType 定位记录集，红线 4）
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', ?, COALESCE(MAX(version_no), 0) + 1,
                       '{"code":"EV-X","reverseBaseOriginal":false}'::jsonb,
                       '{"eventSource":{"id":1,"code":"ES-X","sourceMode":"TARGET_TABLE",
                                        "targetType":"PAY_ORDER","baseView":"v_tgt_pay_order"}}'::jsonb,
                       'x-hash', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'accounting_event' AND config_id = ?
                """, EVENT_ID, EVENT_ID);
    }

    private long createOrder(int day, String bizNo, String remark) {
        long lineId = jdbc.queryForObject("SELECT min(id) FROM interface_line", Long.class);
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version,
                                           source_payload_hash, remark)
                VALUES ('PAY_ORDER', ?, ?, 'GENERATED', ?, ?, 1, ?, ?)
                """, bizNo, LocalDate.of(2099, 1, day), lineId,
                "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + uuid(), remark);
        return jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, bizNo);
    }

    private static String bizNo() {
        return "ORD-X-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private byte[] exportFile(String url) throws Exception {
        MvcResult async = mockMvc.perform(get(url))
                .andExpect(request().asyncStarted())
                .andReturn();
        return mockMvc.perform(asyncDispatch(async))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
    }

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

    /** JSON 值 → 单元格字符串：null 节点为空单元格（可空列口径一致） */
    private static String textOf(JsonNode node) {
        return node == null || node.isNull() ? "" : node.asText();
    }

    /** 冲销状态单元格：null 写空单元格，非空输出字典中文文案 */
    private static String reversalStatusLabel(JsonNode node) {
        return node == null || node.isNull() ? "" : statusLabel(node.asText());
    }

    private JsonNode onlineRows(String query) throws Exception {
        String body = mockMvc.perform(get("/api/v1/accounting-events/" + EVENT_ID + "/records" + query))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("list");
    }

    @Test
    void 导出行集与在线JSON一致() throws Exception {
        String remark1 = "失败原因示例 " + bizNo();
        // 批大小=2：种 5 条记录迫使 keyset 循环跨 3 批执行
        createOrder(3, bizNo(), "备注 " + bizNo());
        createOrder(5, bizNo(), remark1);
        createOrder(7, bizNo(), "备注 " + bizNo());
        createOrder(9, bizNo(), "备注 " + bizNo());
        createOrder(10, bizNo(), "处理说明 " + bizNo());
        String query = "?dateFrom=2099-01-01&dateTo=2099-01-20";

        byte[] bytes = exportFile("/api/v1/accounting-events/" + EVENT_ID + "/records/export" + query);
        List<List<String>> sheet = readSheet(bytes);
        JsonNode rows = onlineRows(query);

        // 表头 = 页面列
        assertThat(sheet.get(0)).containsExactly("业务单号", "会计日期", "账务状态", "冲销状态", "remark（完整）");
        // 行集逐行相等（JSON 行键 → 列顺序：biz_no/accounting_date/accounting_status/reversal_status/remark）
        assertThat(sheet).hasSize(rows.size() + 1);
        for (int i = 0; i < rows.size(); i++) {
            JsonNode row = rows.get(i);
            assertThat(sheet.get(i + 1)).containsExactly(
                    row.get("biz_no").asText(),
                    row.get("accounting_date").asText(),
                    statusLabel(row.get("accounting_status").asText()),
                    reversalStatusLabel(row.get("reversal_status")),
                    textOf(row.get("remark")));
        }
        // remark 完整随行（含失败定位文案）
        assertThat(sheet.stream().skip(1).map(r -> r.get(4)).toList())
                .anySatisfy(v -> assertThat(v).isEqualTo(remark1));
    }

    @Test
    void 导出筛选参数与在线一致且跨度守卫生效() throws Exception {
        String remark = "=1+1 生成失败 " + bizNo();
        createOrder(5, bizNo(), "备注 " + bizNo());
        createOrder(10, bizNo(), remark);
        // status 过滤与在线一致：导出仅匹配状态行（种 GENERATED 与 GENERATED_ERROR 各一条）
        jdbc.update("UPDATE target_record SET accounting_status = 'GENERATED_ERROR' WHERE remark = ?", remark);
        String query = "?dateFrom=2099-01-01&dateTo=2099-01-20&status=GENERATED_ERROR";
        byte[] bytes = exportFile("/api/v1/accounting-events/" + EVENT_ID + "/records/export" + query);
        List<List<String>> sheet = readSheet(bytes);
        JsonNode rows = onlineRows(query);
        assertThat(sheet).hasSize(rows.size() + 1);
        assertThat(rows.size()).isEqualTo(1);
        assertThat(sheet.get(1).get(0)).isEqualTo(rows.get(0).get("biz_no").asText());

        // 跨度守卫与在线一致（32 天 → 400 ACC_QUERY_SPAN_TOO_LARGE）
        mockMvc.perform(get("/api/v1/accounting-events/" + EVENT_ID + "/records/export"
                        + "?dateFrom=2099-01-01&dateTo=2099-02-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_QUERY_SPAN_TOO_LARGE"));
    }

    @Test
    void 导出响应头与空结果只有表头() throws Exception {
        MvcResult async = mockMvc.perform(
                        get("/api/v1/accounting-events/" + EVENT_ID + "/records/export?dateFrom=2099-02-01&dateTo=2099-02-20"))
                .andExpect(request().asyncStarted())
                .andReturn();
        MvcResult mvc = mockMvc.perform(asyncDispatch(async)).andExpect(status().isOk()).andReturn();
        // Content-Disposition（RFC 5987 filename*）与 xlsx Content-Type
        assertThat(mvc.getResponse().getHeader("Content-Disposition"))
                .startsWith("attachment; filename*=UTF-8''")
                .contains(java.net.URLEncoder.encode("事件账务导出.xlsx", java.nio.charset.StandardCharsets.UTF_8));
        assertThat(mvc.getResponse().getContentType()).contains(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        // 空结果：只有表头
        assertThat(readSheet(mvc.getResponse().getContentAsByteArray())).hasSize(1);
    }

    @Test
    void 导出超限返回422统一错误体() throws Exception {
        // 上限调低为 5：种 6 条记录触发 422
        for (int day : new int[]{3, 4, 5, 6, 8, 9}) {
            createOrder(day, bizNo(), "备注 " + day);
        }
        mockMvc.perform(get("/api/v1/accounting-events/" + EVENT_ID + "/records/export"
                        + "?dateFrom=2099-01-01&dateTo=2099-01-20"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ACC_EXPORT_TOO_LARGE"))
                .andExpect(jsonPath("$.details.total").value(6))
                .andExpect(jsonPath("$.details.maxRows").value(5));
    }

    @Test
    void 导出remark文本列公式前缀转义() throws Exception {
        createOrder(15, bizNo(), "=1+1");
        byte[] bytes = exportFile("/api/v1/accounting-events/" + EVENT_ID + "/records/export"
                + "?dateFrom=2099-01-01&dateTo=2099-01-20");
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = workbook.getSheetAt(0);
            Row dataRow = sheet.getRow(1);
            // remark 列（第 5 列，0 起）：值原样保留 + quote-prefix 样式（Excel 按文本展示不执行公式）
            assertThat(dataRow.getCell(4).getStringCellValue()).isEqualTo("=1+1");
            assertThat(dataRow.getCell(4).getCellStyle().getQuotePrefixed()).isTrue();
        }
    }
}
