package com.fmp.accounting.reporting.api;

import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryKind;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherFamily;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.posting.service.VoucherPostingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 报表分页行数上限集成测试（工单 05 评审收口，S1 HTTP 边界）：分页与导出同一行数口径
 * （fmp.export.max-rows，经 @DynamicPropertySource 调低为 3）——科目明细账与科目余额表
 * 分页聚合行超限返回 422 统一错误体（REPORT_RESULT_TOO_LARGE，details.total/maxRows），
 * 防止 12 个月大范围全量聚合失控；上限内正常返回 200。
 */
@AutoConfigureMockMvc(addFilters = false)
class SubjectLedgerReportPageLimitIT extends AbstractPostingIT {

    private static final LocalDate JAN_DATE = LocalDate.of(2099, 1, 15);
    private static final LocalDate FEB_DATE = LocalDate.of(2099, 2, 10);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;

    @DynamicPropertySource
    static void exportProps(DynamicPropertyRegistry r) {
        r.add("fmp.export.max-rows", () -> "3");
    }

    // 两个末级三级科目 × 两个月有发生 → 4 行聚合 > 上限 3（一借一贷配平，行数不变）
    private void seedTwoSubjectsTwoMonths() {
        String base = "RB" + uuid();
        long l1 = insertSubject(base + "2", 1, null);
        long l2 = insertSubject(base + "21", 2, l1);
        long l3a = insertSubject(base + "211", 3, l2);
        long l3b = insertSubject(base + "212", 3, l2);
        postAndApply(JAN_DATE, List.of(ledgerLine(l3a, Direction.DEBIT, "100.00"), ledgerLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(FEB_DATE, List.of(ledgerLine(l3a, Direction.DEBIT, "50.00"), ledgerLine(l3b, Direction.CREDIT, "50.00")));
    }

    private long insertSubject(String code, int level, Long parentId) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status, parent_id)
                VALUES (?, '分页上限科目', ?, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN', ?)
                """, code, level, parentId);
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, code);
    }

    private EntryLineDraft ledgerLine(long subjectId, Direction direction, String amount) {
        return new EntryLineDraft(subjectId, "RB-SNAP", "分页上限科目", direction,
                new BigDecimal(amount), "CNY", targetRecordId(), ruleReleaseId(), null);
    }

    private void postAndApply(LocalDate date, List<EntryLineDraft> lines) {
        VoucherDraft draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL, date,
                "分页上限夹具 " + uuid(), null, null, null, ruleReleaseId(), null, null, OPERATOR, lines);
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
    }

    @Test
    void 明细账分页聚合行超限返回422统一错误体() throws Exception {
        seedTwoSubjectsTwoMonths();

        mockMvc.perform(get("/api/v1/reports/subject-ledger")
                        .param("monthFrom", "2099-01").param("monthTo", "2099-02"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REPORT_RESULT_TOO_LARGE"))
                .andExpect(jsonPath("$.details.total").value(4))
                .andExpect(jsonPath("$.details.maxRows").value(3));

        // 上限内（余额非零延续到 2099-03 → 2 行 ≤ 3）正常返回
        mockMvc.perform(get("/api/v1/reports/subject-ledger")
                        .param("monthFrom", "2099-03").param("monthTo", "2099-03"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void 余额表分页聚合行超限返回422统一错误体() throws Exception {
        seedTwoSubjectsTwoMonths();

        mockMvc.perform(get("/api/v1/reports/subject-balances")
                        .param("dimension", "MONTH").param("from", "2099-01").param("to", "2099-02").param("level", "3"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REPORT_RESULT_TOO_LARGE"))
                .andExpect(jsonPath("$.details.total").value(4))
                .andExpect(jsonPath("$.details.maxRows").value(3));
    }
}
