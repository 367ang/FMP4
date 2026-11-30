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
import org.junit.jupiter.api.BeforeEach;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 业财对账导出端点集成测试（工单 13，§10.3 统一导出，S1 HTTP 边界）：导出 xlsx 解析后的
 * 行集 = 同条件在线分页 JSON 全部行（逐行逐列，状态/差异类型列按中文文案比较——含跳 A
 * 业务值/锚点值/账务值/差额四列与「类型（提示项标注）」）、超限 422 统一错误体（行数上限经
 * @DynamicPropertySource 调低为 2）、Content-Disposition 文件名「业财对账_<from>_<to>.xlsx」。
 * 行已在服务层内存合并（范围 ≤31 天 + 行数上限约束），无需 keyset。
 */
@AutoConfigureMockMvc(addFilters = false)
class ReconciliationExportIT extends AbstractPostingIT {

    private static final LocalDate JAN_DATE = LocalDate.of(2099, 1, 15);
    private static final long EVENT_ID = 998003L;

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
        r.add("fmp.export.max-rows", () -> "2");
    }

    @BeforeEach
    void cleanAndSeed() {
        jdbc.update("DELETE FROM target_record_history");
        jdbc.update("DELETE FROM tgt_pay_order");
        jdbc.update("DELETE FROM target_record WHERE target_type = 'PAY_ORDER'");
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', ?, 1,
                       '{"classes":[{"voucherTemplateId":1,"rules":[{"fields":[{"voucherFieldCode":"AMT",
                          "valueMethod":"SOURCE_FIELD","sourceField":"amount","symbol":"+1","concatOrder":0}]}]}]}'::jsonb,
                       '{"eventSource":{"id":1,"code":"ES-EXP","sourceMode":"TARGET_TABLE",
                                       "targetType":"PAY_ORDER","baseView":"v_tgt_pay_order"},
                         "voucherTemplates":[{"id":1,"code":"T-EXP","name":"对账导出凭证表","fields":[
                            {"field_code":"AMT","field_name":"金额","field_type":"DECIMAL","summary_method":"SUM",
                             "display_order":1}]}]}'::jsonb,
                       'exp-hash', DATE '2026-01-01', 'it-core'
                WHERE NOT EXISTS (SELECT 1 FROM rule_release
                                   WHERE config_type = 'accounting_event' AND config_id = ?)
                """, EVENT_ID, EVENT_ID);
    }

    // ------------------------------------------------------------- 夹具（照 ReconciliationReportIT 精简）

    private long createOrder(String bizNo, String amount, String currency, String status) {
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, ?, ?, (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, bizNo, JAN_DATE, status, "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + uuid());
        long id = jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, bizNo);
        jdbc.update("INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction, currency) VALUES (?, ?, ?, 'PAY', ?)",
                id, JAN_DATE, new BigDecimal(amount), currency);
        return id;
    }

    private long insertSubject(String code) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                VALUES (?, '导出科目', 3, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN')
                """, code);
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, code);
    }

    private long postForward(long targetId, long subjectId, String debit, String credit) {
        long releaseId = releaseIdOf();
        VoucherDraft draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL, JAN_DATE,
                "导出夹具 " + uuid(), null, targetId, EVENT_ID, releaseId, null, null, OPERATOR,
                List.of(expLine(subjectId, Direction.DEBIT, debit, targetId, releaseId),
                        expLine(subjectId, Direction.CREDIT, credit, targetId, releaseId)));
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, java.util.Map.of("AMT", debit));
        return voucherId;
    }

    private EntryLineDraft expLine(long subjectId, Direction direction, String amount,
                                   long targetRecordId, long ruleReleaseId) {
        return new EntryLineDraft(subjectId, "EXP-SNAP", "导出科目", direction,
                new BigDecimal(amount), "CNY", targetRecordId, ruleReleaseId, null);
    }

    /** 事件冻结快照 release_id（分录 rule_release_id 引用 → 系统分录校验与跳 B 比对可用） */
    private long releaseIdOf() {
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_type = 'accounting_event' AND config_id = ?",
                Long.class, EVENT_ID);
    }

    // ------------------------------------------------------------- 导出 = 在线（含跳 A 列与差异类型中文）

    @Test
    void 导出与在线一致_两行() throws Exception {
        long subjectId = insertSubject("EX" + uuid());
        String bizNoDiff = "ORD-EXP-EQ-" + uuid();
        long targetDiff = createOrder(bizNoDiff, "100.00", "CNY", "GENERATED");
        postForward(targetDiff, subjectId, "90.00", "90.00");
        String bizNoNew = "ORD-EXP-EQ2-" + uuid();
        createOrder(bizNoNew, "50.00", "CNY", "NEW");

        List<List<String>> sheet = readSheet(exportFile(
                "/api/v1/reports/reconciliation/export?eventId=" + EVENT_ID
                        + "&dateFrom=2099-01-01&dateTo=2099-01-31"));
        JsonNode online = onlineRows("?eventId=" + EVENT_ID + "&dateFrom=2099-01-01&dateTo=2099-01-31");
        assertThat(sheet).hasSize(online.size() + 1); // 表头 + 数据行
        assertThat(sheet.get(0)).containsExactly("业务单号", "会计日期", "状态", "冲销状态", "正向凭证号",
                "业务值", "锚点值", "账务值", "差额", "币种", "净额", "类型（提示项标注）", "备注");
        for (int i = 0; i < online.size(); i++) {
            JsonNode row = online.get(i);
            List<String> exported = sheet.get(i + 1);
            String bizCell = row.path("manualVoucher").asBoolean()
                    ? "财务自录 " + row.path("voucherNo").asText() : row.path("bizNo").asText();
            assertThat(exported.get(0)).isEqualTo(bizCell);
            assertThat(exported.get(1)).isEqualTo(row.path("accountingDate").asText());
            assertThat(exported.get(2)).isEqualTo(row.path("accountingStatusLabel").asText());
            assertThat(exported.get(5)).isEqualTo(row.path("businessValue").asText(""));
            assertThat(exported.get(6)).isEqualTo(row.path("anchorValue").asText(""));
            assertThat(exported.get(7)).isEqualTo(row.path("voucherValue").asText(""));
            assertThat(exported.get(8)).isEqualTo(row.path("varianceAmount").asText(""));
            assertThat(exported.get(10)).isEqualTo(row.path("netAmount").asText());
            // 差异类型中文 + 提示项标注（多个以「、」连接）：跳 B 不一致行（阻断无后缀）+ 跳 A 提示项
            JsonNode diffItems = row.path("diffTypes");
            List<String> labels = new ArrayList<>();
            for (JsonNode diffItem : diffItems) {
                String type = diffItem.path("type").asText();
                String label = "TARGET_VOUCHER_MISMATCH".equals(type) ? "目标与凭证金额不一致"
                        : "NO_SOURCE_HISTORY".equals(type) ? "无来源历史" : type;
                labels.add(diffItem.path("advisory").asBoolean() ? label + "（提示项）" : label);
            }
            assertThat(exported.get(11)).isEqualTo(labels.isEmpty() ? "无差异" : String.join("、", labels));
        }
    }

    @Test
    void 导出超限返回422统一错误体() throws Exception {
        // 在线分页查询先触发行数上限（REPORT_RESULT_TOO_LARGE——两路共用同款预检），
        // 导出端点独立校验 REPORT_EXPORT_TOO_LARGE：上限 2 行内建 3 行目标记录
        createOrder("ORD-EXP-L1-" + uuid(), "10.00", "CNY", "NEW");
        createOrder("ORD-EXP-L2-" + uuid(), "20.00", "CNY", "NEW");
        createOrder("ORD-EXP-L3-" + uuid(), "30.00", "CNY", "NEW");

        mockMvc.perform(get("/api/v1/reports/reconciliation/export")
                        .param("eventId", String.valueOf(EVENT_ID))
                        .param("dateFrom", "2099-01-01").param("dateTo", "2099-01-31"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REPORT_RESULT_TOO_LARGE"));
    }

    @Test
    void 导出文件名与下载头() throws Exception {
        createOrder("ORD-EXP-FN-" + uuid(), "10.00", "CNY", "NEW");
        MvcResult async = mockMvc.perform(get("/api/v1/reports/reconciliation/export")
                        .param("eventId", String.valueOf(EVENT_ID))
                        .param("dateFrom", "2099-01-01").param("dateTo", "2099-01-31"))
                .andExpect(request().asyncStarted())
                .andReturn();
        mockMvc.perform(asyncDispatch(async))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename*=UTF-8''" + java.net.URLEncoder.encode(
                                "业财对账_2099-01-01_2099-01-31.xlsx", java.nio.charset.StandardCharsets.UTF_8)
                                .replace("+", "%20")));
    }

    // ------------------------------------------------------------- 请求与解析辅助（照 SubjectBalanceExportIT）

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
        String body = mockMvc.perform(get("/api/v1/reports/reconciliation" + query)
                        .param("pageSize", "200"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("list");
    }
}
