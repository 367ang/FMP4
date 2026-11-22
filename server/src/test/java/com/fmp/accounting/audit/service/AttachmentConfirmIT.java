package com.fmp.accounting.audit.service;

import com.fmp.accounting.audit.domain.Attachment;
import com.fmp.accounting.posting.service.ManualVoucherService;
import com.fmp.accounting.posting.service.ManualVoucherService.ManualLineCommand;
import com.fmp.accounting.posting.service.ManualVoucherService.ManualVoucherCommand;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestDb;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 附件确认流集成测试（P4-11；MinIO 私有桶，经 ATTACHMENT_IT_LOCAL=true 启用）：
 * 临时上传 → 凭证保存事务内确认绑定 → 失效附件拒绝；超时临时对象定时清理。
 */
@SpringBootTest
@org.junit.jupiter.api.Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.audit.service.AttachmentConfirmIT#isLocalEnabled",
        disabledReason = "未设置 ATTACHMENT_IT_LOCAL=true，跳过本地 MinIO 集成测试")
class AttachmentConfirmIT {

    static boolean isLocalEnabled() {
        return "true".equalsIgnoreCase(System.getenv("ATTACHMENT_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
    }

    @Autowired
    private AttachmentService attachmentService;

    @Autowired
    private ManualVoucherService manualVoucherService;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private byte[] pdf() {
        return "%PDF-1.4 confirm-it".getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void 临时上传随凭证事务确认绑定() {
        Attachment temp = attachmentService.uploadTemp("invoice.pdf", "application/pdf",
                new ByteArrayInputStream(pdf()), pdf().length, "it-core");
        assertThat(temp.getStatus()).isEqualTo("PENDING");

        long voucherId = saveVoucher(List.of(temp.getId()));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, object_type, object_id FROM attachment WHERE id = ?", temp.getId());
        assertThat(row.get("status")).isEqualTo("CONFIRMED");
        assertThat(row.get("object_id").toString()).isEqualTo(String.valueOf(voucherId));
    }

    @Test
    void 已失效附件拒绝保存() {
        Attachment temp = attachmentService.uploadTemp("invoice2.pdf", "application/pdf",
                new ByteArrayInputStream(pdf()), pdf().length, "it-core");
        // 该附件被其他凭证先占用（模拟并发/重放）
        attachmentService.confirm(List.of(temp.getId()), "voucher", "other-object");

        long templateId = ensureManualTemplate();
        ensureSubject("1002");
        ensureSubject("2202");
        var command = new ManualVoucherCommand(templateId, LocalDate.of(2099, 1, 15), "附件失效凭证",
                null, List.of(new ManualLineCommand("1002", "DR", new BigDecimal("100.00"), "摘要", null),
                new ManualLineCommand("2202", "CR", new BigDecimal("100.00"), "摘要", null)),
                List.of(temp.getId()), "mv-att-" + UUID.randomUUID(), "it-core");

        assertThatThrownBy(() -> manualVoucherService.save(command))
                .isInstanceOf(BizException.class);
        // 整单拒绝：不产生凭证孤儿绑定
        Integer bound = jdbc.queryForObject(
                "SELECT count(*) FROM attachment WHERE id = ? AND object_id = 'other-object'", Integer.class, temp.getId());
        assertThat(bound).isEqualTo(1);
    }

    @Test
    void 超时临时对象定时清理() throws Exception {
        Attachment temp = attachmentService.uploadTemp("stale.pdf", "application/pdf",
                new ByteArrayInputStream(pdf()), pdf().length, "it-core");
        // 把上传时间回拨到保留期之前（默认 24h）
        jdbc.update("UPDATE attachment SET uploaded_at = now() - interval '25 hours' WHERE id = ?", temp.getId());

        attachmentService.cleanupPendingAttachments();

        assertThat(attachmentService.findMeta(temp.getId())).isNull();
    }

    // ------------------------------------------------------------- 夹具

    private long saveVoucher(List<Long> attachmentIds) {
        long templateId = ensureManualTemplate();
        ensureSubject("1002");
        ensureSubject("2202");
        var command = new ManualVoucherCommand(templateId, LocalDate.of(2099, 1, 15), "附件确认凭证",
                null, List.of(new ManualLineCommand("1002", "DR", new BigDecimal("100.00"), "摘要", null),
                new ManualLineCommand("2202", "CR", new BigDecimal("100.00"), "摘要", null)),
                attachmentIds, "mv-att-" + UUID.randomUUID(), "it-core");
        return manualVoucherService.save(command).voucherId();
    }

    private long ensureManualTemplate() {
        jdbc.update("""
                INSERT INTO voucher_template (code, name, description, status, effective_from, request_id)
                SELECT 'VT_MANUAL_IT', '手工凭证测试表', 'P4-11', 'FROZEN', DATE '2026-01-01', ?
                WHERE NOT EXISTS (SELECT 1 FROM voucher_template WHERE code = 'VT_MANUAL_IT')
                """, "VT_MANUAL_IT-" + UUID.randomUUID());
        Long templateId = jdbc.queryForObject(
                "SELECT id FROM voucher_template WHERE code = 'VT_MANUAL_IT'", Long.class);
        jdbc.update("""
                INSERT INTO voucher_template_field (template_id, field_code, field_name, field_type,
                                                    required, precision, summary_method, reversal_flag, display_order)
                SELECT ?, 'AMOUNT', '金额', 'DECIMAL', true, 2, 'SUM', false, 10
                WHERE NOT EXISTS (SELECT 1 FROM voucher_template_field
                                  WHERE template_id = ? AND field_code = 'AMOUNT')
                """, templateId, templateId);
        jdbc.update("""
                INSERT INTO voucher_template_field (template_id, field_code, field_name, field_type,
                                                    required, length, summary_method, reversal_flag, display_order)
                SELECT ?, 'DIRECTION', '借贷方向', 'CHAR', true, 4, 'NONE', false, 20
                WHERE NOT EXISTS (SELECT 1 FROM voucher_template_field
                                  WHERE template_id = ? AND field_code = 'DIRECTION')
                """, templateId, templateId);
        jdbc.update("""
                INSERT INTO voucher_template_field (template_id, field_code, field_name, field_type,
                                                    required, length, summary_method, reversal_flag, display_order)
                SELECT ?, 'SUBJECT', '科目', 'CHAR', true, 32, 'NONE', false, 30
                WHERE NOT EXISTS (SELECT 1 FROM voucher_template_field
                                  WHERE template_id = ? AND field_code = 'SUBJECT')
                """, templateId, templateId);
        return templateId;
    }

    private void ensureSubject(String code) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                SELECT ?, '测试科目', 3, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN'
                WHERE NOT EXISTS (SELECT 1 FROM subject WHERE code = ?)
                """, code, code);
    }
}
