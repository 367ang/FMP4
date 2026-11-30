package com.fmp.accounting.reporting.api;

import com.fmp.accounting.posting.service.AbstractPostingIT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 业财对账行数上限集成测试（工单 12，S1 HTTP 边界）：行数上限经 @DynamicPropertySource
 * 调低为 2——对账锚点行超限返回 422 统一错误体（REPORT_RESULT_TOO_LARGE，
 * details.total/maxRows）；上限内正常返回 200。
 */
@AutoConfigureMockMvc(addFilters = false)
class ReconciliationReportPageLimitIT extends AbstractPostingIT {

    private static final LocalDate JAN_DATE = LocalDate.of(2099, 1, 15);
    private static final long EVENT_ID = 997001L;

    @Autowired
    private MockMvc mockMvc;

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
                       '{}'::jsonb,
                       '{"eventSource":{"id":1,"code":"ES-LIM","sourceMode":"TARGET_TABLE",
                                       "targetType":"PAY_ORDER","baseView":"v_tgt_pay_order"}}'::jsonb,
                       'lim-hash', DATE '2026-01-01', 'it-core'
                WHERE NOT EXISTS (SELECT 1 FROM rule_release
                                   WHERE config_type = 'accounting_event' AND config_id = ?)
                """, EVENT_ID, EVENT_ID);
    }

    private void createOrder(String bizNo, int day) {
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, ?, 'NEW', (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, bizNo, LocalDate.of(2099, 1, day), "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + uuid());
        long id = jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, bizNo);
        jdbc.update("INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction, currency) VALUES (?, ?, 10.00, 'PAY', 'CNY')",
                id, LocalDate.of(2099, 1, day));
    }

    @Test
    void 对账行数超限返回422统一错误体() throws Exception {
        createOrder("ORD-LIM-1-" + uuid(), 5);
        createOrder("ORD-LIM-2-" + uuid(), 10);
        createOrder("ORD-LIM-3-" + uuid(), 15);

        mockMvc.perform(get("/api/v1/reports/reconciliation")
                        .param("eventId", String.valueOf(EVENT_ID))
                        .param("dateFrom", "2099-01-01").param("dateTo", "2099-01-31"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REPORT_RESULT_TOO_LARGE"))
                .andExpect(jsonPath("$.details.total").value(3))
                .andExpect(jsonPath("$.details.maxRows").value(2));
    }

    @Test
    void 上限内正常返回200() throws Exception {
        createOrder("ORD-LIM-OK-" + uuid(), 5);
        createOrder("ORD-LIM-OK2-" + uuid(), 10);

        mockMvc.perform(get("/api/v1/reports/reconciliation")
                        .param("eventId", String.valueOf(EVENT_ID))
                        .param("dateFrom", "2099-01-01").param("dateTo", "2099-01-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }
}
