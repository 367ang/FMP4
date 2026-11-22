package com.fmp.accounting.posting.service;

import com.fmp.accounting.posting.service.ManualVoucherService.ManualLineCommand;
import com.fmp.accounting.posting.service.ManualVoucherService.ManualVoucherCommand;
import com.fmp.accounting.shared.api.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 手工凭证复核链路集成测试（P4-11；真实 PostgreSQL，§6.6）。
 *
 * <p>S1 级账务验收用例（任务包 11 DoD）：不平整单拒绝、未审核可查不进汇总（红线 2）、
 * 复核通过只一次投影（ATS-4：CAS + ledger 幂等）、并发复核防重（凭证版本 + 前置状态）、
 * 驳回重提闭环、已生效不可编辑。
 */
class ManualVoucherIT extends AbstractPostingIT {

    @Autowired
    private ManualVoucherService manualVoucherService;
    @Autowired
    private ProjectionService projectionService;

    // ------------------------------------------------------------- 夹具

    /** 生效凭证表（FROZEN）+ 黄金口径字段清单（AMOUNT/DIRECTION/SUBJECT/SUMMARY），幂等 */
    private long ensureManualTemplate() {
        jdbc.update("""
                INSERT INTO voucher_template (code, name, description, status, effective_from, request_id)
                SELECT 'VT_MANUAL_IT', '手工凭证测试表', 'P4-11', 'FROZEN', DATE '2026-01-01', ?
                WHERE NOT EXISTS (SELECT 1 FROM voucher_template WHERE code = 'VT_MANUAL_IT')
                """, "VT_MANUAL_IT-" + uuid());
        Long templateId = jdbc.queryForObject(
                "SELECT id FROM voucher_template WHERE code = 'VT_MANUAL_IT'", Long.class);
        jdbc.update("""
                INSERT INTO voucher_template_field (template_id, field_code, field_name, field_type,
                                                    required, length, precision, summary_method,
                                                    reversal_flag, display_order)
                SELECT ?, 'AMOUNT', '金额', 'DECIMAL', true, NULL, 2, 'SUM', false, 10
                WHERE NOT EXISTS (SELECT 1 FROM voucher_template_field
                                  WHERE template_id = ? AND field_code = 'AMOUNT')
                """, templateId, templateId);
        jdbc.update("""
                INSERT INTO voucher_template_field (template_id, field_code, field_name, field_type,
                                                    required, length, precision, summary_method,
                                                    reversal_flag, display_order)
                SELECT ?, 'DIRECTION', '借贷方向', 'CHAR', true, 4, NULL, 'NONE', false, 20
                WHERE NOT EXISTS (SELECT 1 FROM voucher_template_field
                                  WHERE template_id = ? AND field_code = 'DIRECTION')
                """, templateId, templateId);
        jdbc.update("""
                INSERT INTO voucher_template_field (template_id, field_code, field_name, field_type,
                                                    required, length, precision, summary_method,
                                                    reversal_flag, display_order)
                SELECT ?, 'SUBJECT', '科目', 'CHAR', true, 32, NULL, 'NONE', false, 30
                WHERE NOT EXISTS (SELECT 1 FROM voucher_template_field
                                  WHERE template_id = ? AND field_code = 'SUBJECT')
                """, templateId, templateId);
        jdbc.update("""
                INSERT INTO voucher_template_field (template_id, field_code, field_name, field_type,
                                                    required, length, precision, summary_method,
                                                    reversal_flag, display_order)
                SELECT ?, 'BIZ_NO', '单据号', 'CHAR', false, 128, NULL, 'NONE', false, 40
                WHERE NOT EXISTS (SELECT 1 FROM voucher_template_field
                                  WHERE template_id = ? AND field_code = 'BIZ_NO')
                """, templateId, templateId);
        return templateId;
    }

    /** 末级生效科目（固定编码，幂等） */
    private void ensureSubject(String code) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                SELECT ?, '测试科目', 3, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN'
                WHERE NOT EXISTS (SELECT 1 FROM subject WHERE code = ?)
                """, code, code);
    }

    private ManualVoucherCommand command(long templateId, List<ManualLineCommand> lines) {
        return new ManualVoucherCommand(templateId, TEST_DATE, "手工凭证 " + uuid(),
                null, lines, null, "mv-" + uuid(), OPERATOR);
    }

    private ManualLineCommand line(String subject, String direction, String amount) {
        return new ManualLineCommand(subject, direction, new BigDecimal(amount), "摘要 " + uuid(), null);
    }

    private Map<String, Object> voucherRow(long voucherId) {
        return jdbc.queryForMap("""
                SELECT review_status, effective_status, voucher_no, reject_reason
                FROM voucher WHERE id = ?
                """, voucherId);
    }

    // ------------------------------------------------------------- 保存（§6.6-1）

    @Test
    void 保存借贷不平_整单拒绝() {
        long templateId = ensureManualTemplate();
        ensureSubject("1002");
        ensureSubject("2202");
        var command = command(templateId, List.of(
                line("1002", "DR", "100.00"),
                line("2202", "CR", "50.00")));

        assertThatThrownBy(() -> manualVoucherService.save(command))
                .isInstanceOf(BizException.class);
        // 整单拒绝：无凭证写入
        assertThat(jdbc.queryForObject("SELECT count(*) FROM voucher", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM entry_line", Integer.class)).isZero();
    }

    @Test
    void 保存PENDING不进汇总_复核通过原子生效() {
        long templateId = ensureManualTemplate();
        ensureSubject("1002");
        ensureSubject("2202");
        var saved = manualVoucherService.save(command(templateId, List.of(
                line("1002", "DR", "100.00"),
                line("2202", "CR", "100.00"))));

        // PENDING + INACTIVE（红线 2 三态分离）：可查、不进汇总/科目层
        Map<String, Object> row = voucherRow(saved.voucherId());
        assertThat(row.get("review_status")).isEqualTo("PENDING");
        assertThat(row.get("effective_status")).isEqualTo("INACTIVE");
        assertThat(row.get("voucher_no").toString()).startsWith("MAN-");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM entry_daily_summary WHERE accounting_date = ?",
                Integer.class, TEST_DATE)).isZero();
        assertThat(projectionService.verifyIntegrity()).isEmpty();

        // 复核通过同一事务：APPROVED + EFFECTIVE + 投影 APPLY（ledger 幂等）
        manualVoucherService.approve(saved.voucherId(), "reviewer-1", "rv-" + uuid());
        row = voucherRow(saved.voucherId());
        assertThat(row.get("review_status")).isEqualTo("APPROVED");
        assertThat(row.get("effective_status")).isEqualTo("EFFECTIVE");
        BigDecimal debit = jdbc.queryForObject("""
                SELECT debit_amount FROM entry_daily_summary WHERE accounting_date = ?
                """, BigDecimal.class, TEST_DATE);
        assertThat(debit).isEqualByComparingTo("100.00");
        Integer ledgerRows = jdbc.queryForObject(
                "SELECT count(*) FROM projection_ledger WHERE voucher_id = ? AND operation = 'APPLY'",
                Integer.class, saved.voucherId());
        assertThat(ledgerRows).isEqualTo(1);

        // ATS-4 通过只应用一次：重复复核被 CAS 拒绝，投影不重复
        assertThatThrownBy(() -> manualVoucherService.approve(saved.voucherId(), "reviewer-2", "rv2-" + uuid()))
                .isInstanceOf(BizException.class)
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_VOUCHER_REVIEW_CONCURRENT"));
        Integer applyRows = jdbc.queryForObject(
                "SELECT count(*) FROM projection_ledger WHERE voucher_id = ? AND operation = 'APPLY'",
                Integer.class, saved.voucherId());
        assertThat(applyRows).isEqualTo(1);
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    @Test
    void 并发复核防重_仅一方成功() throws Exception {
        long templateId = ensureManualTemplate();
        ensureSubject("1002");
        ensureSubject("2202");
        var saved = manualVoucherService.save(command(templateId, List.of(
                line("1002", "DR", "100.00"),
                line("2202", "CR", "100.00"))));

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<String> outcomes = new CopyOnWriteArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            pool.submit(() -> {
                try {
                    start.await();
                    manualVoucherService.approve(saved.voucherId(), "reviewer-" + idx, "rv-" + idx);
                    outcomes.add("OK");
                } catch (BizException e) {
                    outcomes.add("REJECT:" + e.getCode());
                } catch (Throwable t) {
                    outcomes.add("EX:" + t.getClass().getSimpleName());
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();

        assertThat(outcomes.stream().filter(o -> o.equals("OK"))).hasSize(1);
        Integer applyRows = jdbc.queryForObject(
                "SELECT count(*) FROM projection_ledger WHERE voucher_id = ? AND operation = 'APPLY'",
                Integer.class, saved.voucherId());
        assertThat(applyRows).isEqualTo(1);
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    // ------------------------------------------------------------- 驳回与重提（§6.6-3）

    @Test
    void 驳回仅改复核状态_重提闭环_已生效不可编辑() {
        long templateId = ensureManualTemplate();
        ensureSubject("1002");
        ensureSubject("2202");
        var saved = manualVoucherService.save(command(templateId, List.of(
                line("1002", "DR", "100.00"),
                line("2202", "CR", "100.00"))));

        // 驳回：仅改复核状态，不产生投影
        manualVoucherService.reject(saved.voucherId(), "金额科目不匹配，请修正", "reviewer-1", "rj-" + uuid());
        Map<String, Object> row = voucherRow(saved.voucherId());
        assertThat(row.get("review_status")).isEqualTo("REJECTED");
        assertThat(row.get("effective_status")).isEqualTo("INACTIVE");
        assertThat(row.get("reject_reason").toString()).contains("金额科目不匹配");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM projection_ledger WHERE voucher_id = ?", Integer.class,
                saved.voucherId())).isZero();

        // 编辑重提：修正分录金额 → PENDING（清驳回原因）
        manualVoucherService.edit(saved.voucherId(), command(templateId, List.of(
                line("1002", "DR", "200.00"),
                line("2202", "CR", "200.00"))));
        row = voucherRow(saved.voucherId());
        assertThat(row.get("review_status")).isEqualTo("PENDING");
        assertThat(row.get("reject_reason")).isNull();
        // 分录已替换
        BigDecimal newAmount = jdbc.queryForObject("""
                SELECT amount FROM entry_line WHERE voucher_id = ? AND line_no = 1
                """, BigDecimal.class, saved.voucherId());
        assertThat(newAmount).isEqualByComparingTo("200.00");

        // 复核通过：生效并按新金额投影
        manualVoucherService.approve(saved.voucherId(), "reviewer-2", "rv-" + uuid());
        BigDecimal debit = jdbc.queryForObject("""
                SELECT debit_amount FROM entry_daily_summary WHERE accounting_date = ?
                """, BigDecimal.class, TEST_DATE);
        assertThat(debit).isEqualByComparingTo("200.00");

        // 已生效不可直接编辑（只能红冲/回滚）
        assertThatThrownBy(() -> manualVoucherService.edit(saved.voucherId(), command(templateId, List.of(
                line("1002", "DR", "300.00"),
                line("2202", "CR", "300.00")))))
                .isInstanceOf(BizException.class)
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_VOUCHER_NOT_EDITABLE"));
    }
}
