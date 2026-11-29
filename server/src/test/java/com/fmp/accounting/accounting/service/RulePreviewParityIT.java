package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.api.AccountingBatchCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldCreateRequest;
import com.fmp.accounting.masterdata.service.VoucherTemplateService;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.rule.api.AccountingClassCreateRequest;
import com.fmp.accounting.rule.api.AccountingEventCreateRequest;
import com.fmp.accounting.rule.api.AccountingEventResponse;
import com.fmp.accounting.rule.api.AccountingRuleFieldRequest;
import com.fmp.accounting.rule.api.AccountingRuleRequest;
import com.fmp.accounting.rule.api.ClassPreviewRequest;
import com.fmp.accounting.rule.api.ClassPreviewResponse;
import com.fmp.accounting.rule.api.EventSourceCreateRequest;
import com.fmp.accounting.rule.api.EventSourceResponse;
import com.fmp.accounting.rule.api.ReleaseResponse;
import com.fmp.accounting.rule.api.SubEventCreateRequest;
import com.fmp.accounting.rule.domain.EventSource;
import com.fmp.accounting.rule.service.AccountingClassService;
import com.fmp.accounting.rule.service.AccountingEventService;
import com.fmp.accounting.rule.service.EventSourceService;
import com.fmp.accounting.shared.api.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 预览与运行期一致性（parity）集成测试（P5-08，ADR-0008「配套守卫」；真实 PostgreSQL）。
 *
 * <p>对同一份配置（先冻结成事件级快照）与同一条目标记录，分别走预览（rule.AccountingClassService，
 * 当前配置）与运行期（accounting 执行批处理器，冻结快照），断言单行 +1/-1 的金额与方向一致、
 * 文本字段多段拼接摘要一致；多段数值字段在冻结处已被守卫拒绝（走到运行期的情况不存在）。
 * 测试代码不受 ArchUnit 约束，可同时使用 rule 与 accounting 的类。
 */
class RulePreviewParityIT extends AbstractPostingIT {

    @BeforeEach
    void cleanTargetRecords() {
        // 共享开发库残留隔离：本夹具只使用 PAY_ORDER 一种目标类型（FK 依赖序：history → tgt → record）
        jdbc.update("DELETE FROM target_record_history");
        jdbc.update("DELETE FROM tgt_pay_order");
        jdbc.update("DELETE FROM target_record WHERE target_type = 'PAY_ORDER'");
    }

    @Autowired
    private EventSourceService eventSourceService;
    @Autowired
    private AccountingEventService accountingEventService;
    @Autowired
    private AccountingClassService accountingClassService;
    @Autowired
    private VoucherTemplateService voucherTemplateService;
    @Autowired
    private AccountingBatchService batchService;
    @Autowired
    private com.fmp.accounting.job.service.BatchWorker batchWorker;
    @Autowired
    private ProjectionService projectionService;

    // ------------------------------------------------------------- parity：预览 = 运行期

    @Test
    void 预览与运行期一致_单行正负金额方向与文本多段拼接() {
        ensureSubject("1002");
        ensureSubject("2202");
        var cfg = buildParityConfig();

        // 同一条目标记录：amount=100.00（预览与运行期同输入）
        String bizNo = "ORD-PARITY-" + uuid();
        long aId = createOrderRecord(bizNo);

        // 预览：分类级样本（基准视图取样，此时视图仅本夹具一行；逐规则一份草稿）
        ClassPreviewResponse preview = accountingClassService.previewClass(
                cfg.classId(), new ClassPreviewRequest(null));
        assertThat(preview.errors()).isEmpty();
        assertThat(preview.sampleCount()).isEqualTo(1);
        Map<String, String> drDraft = draftOf(preview, "DR");
        Map<String, String> crDraft = draftOf(preview, "CR");

        // 运行期：执行批（冻结快照）处理同一目标记录
        long batchId = batchService.create(new AccountingBatchCreateRequest(
                cfg.eventReleaseId(), cfg.sourceReleaseId(), cfg.eventId(),
                TEST_DATE, TEST_DATE, false, "parity-" + uuid(), OPERATOR)).batchId();
        batchWorker.tick();
        assertThat(jdbc.queryForObject(
                "SELECT accounting_status FROM target_record WHERE id = ?", String.class, aId))
                .isEqualTo("GENERATED");

        Long voucherId = jdbc.queryForObject(
                "SELECT id FROM voucher WHERE target_record_id = ? AND entry_kind = 'NORMAL'",
                Long.class, aId);
        // 单行 +1：金额与方向一致（attrs 保留含符号计算原值，红线 1 十进制字符串）
        Map<String, String> drAttrs = attrsOf(voucherId, 1);
        assertThat(drAttrs.get("AMOUNT")).isEqualTo(drDraft.get("AMOUNT"));
        assertThat(drAttrs.get("DIRECTION")).isEqualTo(drDraft.get("DIRECTION"));
        assertThat(drAttrs.get("SUBJECT")).isEqualTo(drDraft.get("SUBJECT"));
        assertThat(jdbc.queryForObject(
                "SELECT direction FROM entry_line WHERE voucher_id = ? AND line_no = 1",
                String.class, voucherId)).isEqualTo("DEBIT");
        assertThat(jdbc.queryForObject(
                "SELECT amount FROM entry_line WHERE voucher_id = ? AND line_no = 1",
                BigDecimal.class, voucherId)).isEqualByComparingTo("100.00");
        // 单行 -1：逐段取反语义一致（-100.00），方向一致
        Map<String, String> crAttrs = attrsOf(voucherId, 2);
        assertThat(crAttrs.get("AMOUNT")).isEqualTo(crDraft.get("AMOUNT"));
        assertThat(crAttrs.get("DIRECTION")).isEqualTo(crDraft.get("DIRECTION"));
        assertThat(jdbc.queryForObject(
                "SELECT direction FROM entry_line WHERE voucher_id = ? AND line_no = 2",
                String.class, voucherId)).isEqualTo("CREDIT");
        // 文本字段多段拼接摘要一致（预览 = 运行期，含凭证头摘要 = 首行 SUMMARY）
        assertThat(drAttrs.get("SUMMARY")).isEqualTo(drDraft.get("SUMMARY"));
        assertThat(drAttrs.get("SUMMARY")).isEqualTo(bizNo + " 成交");
        assertThat(jdbc.queryForObject(
                "SELECT summary FROM voucher WHERE id = ?", String.class, voucherId))
                .isEqualTo(drDraft.get("SUMMARY"));
        // attempt SUCCEEDED + 同事务投影完整
        assertThat(attemptStatus(batchId, "SUCCEEDED")).isEqualTo(1);
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    // ------------------------------------------------------------- 守卫：多段数值冻结即拒绝

    @Test
    void 多段数值字段冻结拒绝_运行期不存在该形态() {
        // 全新来源 + 事件（事件与来源一对一）：数值字段 AMOUNT 配两行取值 → 冻结拒绝
        EventSourceResponse source = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "来源-守卫", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_pay_order", null, null, requestId()));
        AccountingEventResponse event = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "守卫事件", null, source.id(),
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingEventService.addSubEvent(event.id(), new SubEventCreateRequest(
                "守卫子事件", null, "target_id", null, "biz_no", "trans_date", 10));
        Long templateId = voucherTemplateService.create(new VoucherTemplateCreateRequest(
                "VT-" + uuid(), "守卫凭证表", null, LocalDate.of(2026, 1, 1), null, requestId())).id();
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "AMOUNT", "金额", "DECIMAL", true, null, 2, "SUM", false, 10));
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "DIRECTION", "借贷方向", "CHAR", true, 4, null, "NONE", false, 20));
        Long classId = accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "守卫分类", null, event.id(),
                accountingEventService.get(event.id()).subEvents().get(0).id(), templateId, null,
                LocalDate.of(2026, 1, 1), null, requestId())).id();
        var rule = accountingClassService.addRule(classId, new AccountingRuleRequest(
                ruleCode(), "守卫分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(classId, rule.id(), new AccountingRuleFieldRequest(
                "AMOUNT", "SOURCE_FIELD", "amount", null, null, "+1", 0));
        accountingClassService.addFieldLine(classId, rule.id(), new AccountingRuleFieldRequest(
                "AMOUNT", "CONSTANT", null, null, "200", "+1", 1));
        accountingClassService.addFieldLine(classId, rule.id(), new AccountingRuleFieldRequest(
                "DIRECTION", "CONSTANT", null, null, "DR", "+1", 0));

        // 冻结拒绝：错误码 + 会计分类/分录规则/凭证字段编码/行数（details.errors）
        assertThatThrownBy(() -> accountingEventService.freeze(event.id(), OPERATOR))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_VALIDATE_FAILED");
        assertThatThrownBy(() -> accountingEventService.freeze(event.id(), OPERATOR))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getDetails().get("errors"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .anyMatch(e -> e.contains("RULE_ACCOUNTING_RULE_FIELD_NUMERIC_MULTI_LINE")
                        && e.contains("class=") && e.contains("rule=")
                        && e.contains("field=AMOUNT") && e.contains("rows=2"));
    }

    // ------------------------------------------------------------- 失败半径：任一段失败整规则无产出

    @Test
    void 取值失败半径一致_文本段取反失败_预览草稿空且运行期置GENERATED_ERROR() {
        // 文本段（SUMMARY ← biz_no）配 symbol=-1：冻结守卫不拦（SUMMARY 非 NUMBER/DECIMAL），
        // 运行期可走到；预览与运行期失败半径对齐
        var cfg = buildFailureConfig();
        String bizNo = "ORD-PARITY-FAIL-" + uuid();
        long aId = createOrderRecord(bizNo);

        // 预览：任一段失败 → 整份草稿为空 + 错误说明与运行期同文
        var preview = accountingClassService.preview(cfg.eventId(),
                new com.fmp.accounting.rule.api.EventClassPreviewRequest(
                        List.of(Map.of("biz_no", bizNo, "amount", "100.00"))));
        assertThat(preview.rows()).hasSize(1);
        assertThat(preview.rows().get(0).errors())
                .containsExactly("数值字段取值非数字（字段 SUMMARY，值 " + bizNo + "）");
        assertThat(preview.rows().get(0).voucher()).isEmpty();

        // 运行期：同一配置（冻结快照）处理同一记录 → GENERATED_ERROR，不写凭证与投影
        long batchId = batchService.create(new AccountingBatchCreateRequest(
                cfg.eventReleaseId(), cfg.sourceReleaseId(), cfg.eventId(),
                TEST_DATE, TEST_DATE, false, "parity-fail-" + uuid(), OPERATOR)).batchId();
        batchWorker.tick();
        Map<String, Object> record = jdbc.queryForMap(
                "SELECT accounting_status, remark FROM target_record WHERE id = ?", aId);
        assertThat(record.get("accounting_status")).isEqualTo("GENERATED_ERROR");
        assertThat(record.get("remark").toString())
                .contains("数值字段取值非数字（字段 SUMMARY，值 " + bizNo + "）");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM voucher WHERE target_record_id = ?", Integer.class, aId)).isZero();
        assertThat(projectionService.verifyIntegrity()).isEmpty();
        assertThat(attemptStatus(batchId, "FAILED")).isEqualTo(1);
    }

    // ------------------------------------------------------------- 夹具

    /** parity 配置句柄：分类/事件/两级发布快照（来源冻结 + 事件级冻结） */
    private record ParityConfig(long classId, long eventId, long sourceReleaseId, long eventReleaseId) {
    }

    /**
     * 完整配置夹具（经产品内服务配置，与执行批共用一条冻结链）：
     * 借方规则（AMOUNT 单行 +1）+ 贷方规则（AMOUNT 单行 -1）+ SUMMARY 文本多段拼接（biz_no + 常数段）。
     */
    private ParityConfig buildParityConfig() {
        EventSourceResponse source = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "来源-parity", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_pay_order", null, null, requestId()));
        AccountingEventResponse event = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "parity事件", null, source.id(),
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null, LocalDate.of(2026, 1, 1), null, requestId()));
        var subEvent = accountingEventService.addSubEvent(event.id(), new SubEventCreateRequest(
                "parity子事件", null, "target_id", null, "biz_no", "trans_date", 10));
        Long templateId = voucherTemplateService.create(new VoucherTemplateCreateRequest(
                "VT-" + uuid(), "parity凭证表", null, LocalDate.of(2026, 1, 1), null, requestId())).id();
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "AMOUNT", "金额", "DECIMAL", true, null, 2, "SUM", false, 10));
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "DIRECTION", "借贷方向", "CHAR", true, 4, null, "NONE", false, 20));
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "SUBJECT", "科目", "CHAR", true, 32, null, "NONE", false, 30));
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "SUMMARY", "摘要", "CHAR", false, 150, null, "NONE", false, 40));
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "BIZ_NO", "单据号", "CHAR", false, 128, null, "NONE", false, 50));
        Long classId = accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "parity分类", null, event.id(), subEvent.id(), templateId, null,
                LocalDate.of(2026, 1, 1), null, requestId())).id();
        var ruleDr = accountingClassService.addRule(classId, new AccountingRuleRequest(
                ruleCode(), "借方分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(classId, ruleDr.id(), new AccountingRuleFieldRequest(
                "AMOUNT", "SOURCE_FIELD", "amount", null, null, "+1", 0));
        accountingClassService.addFieldLine(classId, ruleDr.id(), new AccountingRuleFieldRequest(
                "DIRECTION", "CONSTANT", null, null, "DR", "+1", 0));
        accountingClassService.addFieldLine(classId, ruleDr.id(), new AccountingRuleFieldRequest(
                "SUBJECT", "CONSTANT", null, null, "1002", "+1", 0));
        accountingClassService.addFieldLine(classId, ruleDr.id(), new AccountingRuleFieldRequest(
                "SUMMARY", "SOURCE_FIELD", "biz_no", null, null, "+1", 0));
        accountingClassService.addFieldLine(classId, ruleDr.id(), new AccountingRuleFieldRequest(
                "SUMMARY", "CONSTANT", null, null, " 成交", "+1", 1));
        accountingClassService.addFieldLine(classId, ruleDr.id(), new AccountingRuleFieldRequest(
                "BIZ_NO", "SOURCE_FIELD", "biz_no", null, null, "+1", 0));
        var ruleCr = accountingClassService.addRule(classId, new AccountingRuleRequest(
                ruleCode(), "贷方分录", null, null, 20, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(classId, ruleCr.id(), new AccountingRuleFieldRequest(
                "AMOUNT", "SOURCE_FIELD", "amount", null, null, "-1", 0));
        accountingClassService.addFieldLine(classId, ruleCr.id(), new AccountingRuleFieldRequest(
                "DIRECTION", "CONSTANT", null, null, "CR", "+1", 0));
        accountingClassService.addFieldLine(classId, ruleCr.id(), new AccountingRuleFieldRequest(
                "SUBJECT", "CONSTANT", null, null, "2202", "+1", 0));
        accountingClassService.addFieldLine(classId, ruleCr.id(), new AccountingRuleFieldRequest(
                "SUMMARY", "SOURCE_FIELD", "biz_no", null, null, "+1", 0));
        accountingClassService.addFieldLine(classId, ruleCr.id(), new AccountingRuleFieldRequest(
                "BIZ_NO", "SOURCE_FIELD", "biz_no", null, null, "+1", 0));

        // 冻结：来源快照（选数）+ 事件级快照（分类/分录取值行/凭证表结构内联，红线 4）
        long sourceReleaseId = eventSourceService.freeze(source.id(), OPERATOR).releaseId();
        ReleaseResponse frozen = accountingEventService.freeze(event.id(), OPERATOR);
        return new ParityConfig(classId, event.id(), sourceReleaseId, frozen.releaseId());
    }

    /** 失败半径配置句柄 */
    private record FailureConfig(long eventId, long sourceReleaseId, long eventReleaseId) {
    }

    /**
     * 失败半径夹具：单规则，SUMMARY（文本段 ← biz_no）配 symbol=-1——运行期文本段取反
     * 确定性失败且冻结守卫不拦（非数值字段），预览与运行期均可真实走到该失败路径。
     */
    private FailureConfig buildFailureConfig() {
        EventSourceResponse source = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "来源-失败半径", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_pay_order", null, null, requestId()));
        AccountingEventResponse event = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "失败半径事件", null, source.id(),
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingEventService.addSubEvent(event.id(), new SubEventCreateRequest(
                "失败半径子事件", null, "target_id", null, "biz_no", "trans_date", 10));
        Long templateId = voucherTemplateService.create(new VoucherTemplateCreateRequest(
                "VT-" + uuid(), "失败半径凭证表", null, LocalDate.of(2026, 1, 1), null, requestId())).id();
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "AMOUNT", "金额", "DECIMAL", true, null, 2, "SUM", false, 10));
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "DIRECTION", "借贷方向", "CHAR", true, 4, null, "NONE", false, 20));
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "SUBJECT", "科目", "CHAR", true, 32, null, "NONE", false, 30));
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "SUMMARY", "摘要", "CHAR", false, 150, null, "NONE", false, 40));
        Long classId = accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "失败半径分类", null, event.id(),
                accountingEventService.get(event.id()).subEvents().get(0).id(), templateId, null,
                LocalDate.of(2026, 1, 1), null, requestId())).id();
        var rule = accountingClassService.addRule(classId, new AccountingRuleRequest(
                ruleCode(), "失败半径分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(classId, rule.id(), new AccountingRuleFieldRequest(
                "AMOUNT", "SOURCE_FIELD", "amount", null, null, "+1", 0));
        accountingClassService.addFieldLine(classId, rule.id(), new AccountingRuleFieldRequest(
                "DIRECTION", "CONSTANT", null, null, "DR", "+1", 0));
        accountingClassService.addFieldLine(classId, rule.id(), new AccountingRuleFieldRequest(
                "SUBJECT", "CONSTANT", null, null, "1002", "+1", 0));
        accountingClassService.addFieldLine(classId, rule.id(), new AccountingRuleFieldRequest(
                "SUMMARY", "SOURCE_FIELD", "biz_no", null, null, "-1", 0));
        long sourceReleaseId = eventSourceService.freeze(source.id(), OPERATOR).releaseId();
        long eventReleaseId = accountingEventService.freeze(event.id(), OPERATOR).releaseId();
        return new FailureConfig(event.id(), sourceReleaseId, eventReleaseId);
    }

    /** 目标记录（PAY_ORDER，amount=100.00，NEW） */
    private long createOrderRecord(String bizNo) {
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, ?, 'NEW', (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, bizNo, TEST_DATE, "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + uuid());
        long id = jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, bizNo);
        jdbc.update("""
                INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction)
                VALUES (?, ?, 100.00, 'PAY')
                """, id, TEST_DATE);
        return id;
    }

    private void ensureSubject(String code) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                SELECT ?, '测试科目', 3, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN'
                WHERE NOT EXISTS (SELECT 1 FROM subject WHERE code = ?)
                """, code, code);
    }

    /** 从分类级预览草稿中按 DIRECTION 值定位单规则草稿 */
    private Map<String, String> draftOf(ClassPreviewResponse preview, String direction) {
        return preview.vouchers().stream()
                .filter(v -> direction.equals(v.get("DIRECTION")))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("预览草稿缺少方向 " + direction));
    }

    private Integer attemptStatus(long batchId, String status) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM accounting_attempt WHERE batch_id = ? AND status = ?",
                Integer.class, batchId, status);
    }

    /** 分录 attrs JSONB 解析（口径 ⑤ 断言辅助） */
    private Map<String, String> attrsOf(long voucherId, int lineNo) {
        try {
            String json = jdbc.queryForObject(
                    "SELECT attrs::text FROM entry_line WHERE voucher_id = ? AND line_no = ?",
                    String.class, voucherId, lineNo);
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(json,
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() { });
        } catch (Exception e) {
            throw new IllegalStateException("分录 attrs JSON 解析失败", e);
        }
    }

    private static String esCode() {
        return "ES-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String evCode() {
        return "EV-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String clsCode() {
        return "CLS-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String ruleCode() {
        return "R-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String requestId() {
        return "req-" + UUID.randomUUID();
    }
}
