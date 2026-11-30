package com.fmp.accounting.reporting.service;

import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryKind;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherFamily;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.posting.service.VoucherPostingService;
import com.fmp.accounting.reporting.api.ReconciliationRow;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 业财对账集成测试（工单 12，S1 服务口径 + S3 posting 写服务夹具；照 RulePreviewParityIT
 * 直接插 rule_release 快照）：跳 B 一致/不一致、MAPPING/多段提示项、五类结构差异、
 * 状态呈现不伪装闭环、手工凭证财务自录来源域、分页与筛选；行数超限 422 见
 * {@code ReconciliationReportPageLimitIT}（HTTP 边界 + 调低上限）。
 *
 * <p>夹具：随机事件 ID + 冻结快照（金额字段判定 + sourceField=amount 的单行 +1 规则，
 * dependency 内联凭证模板 SUM 数值字段）；凭证经 posting 写服务种出并投影。
 */
class ReconciliationReportIT extends AbstractPostingIT {

    /** 专用测试期间（远离业务期间） */
    private static final LocalDate JAN_DATE = LocalDate.of(2099, 1, 15);
    private static final LocalDate FEB_DATE = LocalDate.of(2099, 2, 10);

    /** 每用例独立事件 ID（快照内联 voucherTemplates 的金额字段 + 单行 SOURCE_FIELD 规则） */
    private long eventId;

    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;
    @Autowired
    private ReconciliationReportService service;

    @BeforeEach
    void cleanAndSeedEvent() {
        jdbc.update("DELETE FROM target_record_history");
        jdbc.update("DELETE FROM tgt_pay_order");
        jdbc.update("DELETE FROM target_record WHERE target_type = 'PAY_ORDER'");
        eventId = 996000L + (uuid().hashCode() & 0xffff);
        // 事件级冻结快照：金额字段 AMT（SUM/DECIMAL/display_order=1 最小 → 分录金额来源），
        // 规则行 sourceField=amount、symbol=+1（跳 B 期望 = |目标行 amount × +1|）
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', ?, 1,
                       '{"classes":[{"voucherTemplateId":1,"rules":[{"fields":[{"voucherFieldCode":"AMT",
                          "valueMethod":"SOURCE_FIELD","sourceField":"amount","symbol":"+1","concatOrder":0}]}]}]}'::jsonb,
                       '{"eventSource":{"id":1,"code":"ES-RC","sourceMode":"TARGET_TABLE",
                                       "targetType":"PAY_ORDER","baseView":"v_tgt_pay_order"},
                         "voucherTemplates":[{"id":1,"code":"T-RC","name":"对账凭证表","fields":[
                            {"field_code":"AMT","field_name":"金额","field_type":"DECIMAL","summary_method":"SUM",
                             "display_order":1}]}]}'::jsonb,
                       'rc-hash', DATE '2026-01-01', 'it-core'
                """, eventId);
    }

    // ------------------------------------------------------------- 夹具

    /** 目标记录（PAY_ORDER，amount/currency 可指定，NEW） */
    private long createOrder(String bizNo, String amount, String currency, String status) {
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, ?, ?, (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, bizNo, JAN_DATE, status, "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + uuid());
        long id = jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, bizNo);
        jdbc.update("INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction, currency) VALUES (?, ?, ?, 'PAY', ?)",
                id, JAN_DATE, new BigDecimal(amount), currency);
        jdbc.update("UPDATE target_record SET accounting_status = ? WHERE id = ?", status, id);
        return id;
    }

    private long insertSubject(String code) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                VALUES (?, '对账科目', 3, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN')
                """, code);
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, code);
    }

    /** 系统正向凭证（落库 + 投影；分录金额手工指定） */
    private long postForward(long targetId, long subjectId, String debit, String credit) {
        long releaseId = releaseIdOf();
        VoucherDraft draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL, JAN_DATE,
                "对账夹具 " + uuid(), null, targetId, eventId, releaseId, null, null, OPERATOR,
                List.of(rcLine(subjectId, Direction.DEBIT, debit, targetId, releaseId),
                        rcLine(subjectId, Direction.CREDIT, credit, targetId, releaseId)));
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", debit));
        return voucherId;
    }

    /** 系统红冲凭证（负数同向 + 互链；落库 + 投影） */
    private long postReversal(long originalId, long subjectId, String amount) {
        long releaseId = releaseIdOf();
        VoucherDraft draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.REVERSAL,
                FEB_DATE, "红冲 " + uuid(), originalId, null, eventId, releaseId, null, null, OPERATOR,
                List.of(rcLine(subjectId, Direction.DEBIT, "-" + amount, targetRecordId(), releaseId),
                        rcLine(subjectId, Direction.CREDIT, "-" + amount, targetRecordId(), releaseId)));
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", amount));
        return voucherId;
    }

    /** 手工凭证（PENDING + INACTIVE；财务自录来源域行） */
    private long postManual(LocalDate date, long subjectId, String amount) {
        VoucherDraft draft = new VoucherDraft(SourceType.MANUAL, VoucherFamily.MAN, EntryKind.NORMAL, date,
                "手工凭证 " + uuid(), null, null, null, null, null, null, OPERATOR,
                List.of(rcLine(subjectId, Direction.DEBIT, amount, null, null),
                        rcLine(subjectId, Direction.CREDIT, amount, null, null)));
        return postingService.post(draft).voucherId();
    }

    private EntryLineDraft rcLine(long subjectId, Direction direction, String amount,
                                   Long targetRecordId, Long ruleReleaseId) {
        return new EntryLineDraft(subjectId, "RC-SNAP", "对账科目", direction,
                new BigDecimal(amount), "CNY", targetRecordId, ruleReleaseId, null);
    }

    /** 事件冻结快照 release_id（凭证分录 rule_release_id 引用同一快照 → 跳 B 可沿配置比对） */
    private long releaseIdOf() {
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_type = 'accounting_event' AND config_id = ?",
                Long.class, eventId);
    }

    // ------------------------------------------------------------- 查询辅助

    private List<ReconciliationRow> rows(String bizNo, String diffType, Integer page, Integer size) {
        return service.page(eventId, "2099-01-01", "2099-01-31", bizNo, diffType, null, page, size).list();
    }

    private static ReconciliationRow byBizNo(List<ReconciliationRow> rows, String bizNo) {
        return rows.stream().filter(r -> bizNo.equals(r.bizNo())).findFirst()
                .orElseThrow(() -> new AssertionError("缺少 bizNo=" + bizNo + " 行"));
    }

    // ------------------------------------------------------------- 跳 B

    @Test
    void 一借一贷差异为0_红冲后发生核对仍为0净额为0() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-RC-OK-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        postForward(targetId, subjectId, "100.00", "100.00");

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(row.diffTypes()).isEmpty();
        assertThat(row.anchorValue()).isEqualTo("100.00");
        assertThat(row.voucherValue()).isEqualTo("100.00");
        assertThat(row.debitAmount()).isEqualTo("100.00");
        assertThat(row.creditAmount()).isEqualTo("100.00");
        assertThat(row.netAmount()).isEqualTo("0.00");
        assertThat(row.businessValue()).isNull(); // 跳 A 占位（工单 13）
        assertThat(row.manualVoucher()).isFalse();

        // 红冲：原记录改 REV_GENERATED、原凭证 REVERSED；发生核对仍 0、净额 0
        jdbc.update("UPDATE target_record SET accounting_status = 'REV_GENERATED', reversal_status = 'REVERSED' WHERE id = ?", targetId);
        ReconciliationRow reversed = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(reversed.diffTypes()).isEmpty();
        assertThat(reversed.accountingStatus()).isEqualTo("REV_GENERATED");
        assertThat(reversed.accountingStatusLabel()).isEqualTo("已红冲");
        assertThat(reversed.netAmount()).isEqualTo("0.00");
    }

    @Test
    void 跳B不一致_分录金额与目标列不符_标TARGET_VOUCHER_MISMATCH() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-RC-MM-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        // 目标列 100.00，分录手工错记 90.00（S3 写服务直种，跳 B 期望 100 ≠ 90）
        postForward(targetId, subjectId, "90.00", "90.00");

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(row.diffTypes()).containsExactly("TARGET_VOUCHER_MISMATCH");
        assertThat(row.anchorValue()).isEqualTo("100.00");
        assertThat(row.voucherValue()).isEqualTo("90.00");

        // 差异类型过滤
        assertThat(rows(null, "TARGET_VOUCHER_MISMATCH", 1, 20)).hasSize(1);
        assertThat(rows(null, "UNBALANCED", 1, 20)).isEmpty();
    }

    @Test
    void MAPPING与多段拼接标AMOUNT_RULE_UNSUPPORTED提示项() {
        long subjectId = insertSubject("RC" + uuid());
        // 快照金额字段规则改为 MAPPING → 提示项
        jdbc.update("""
                UPDATE rule_release SET content_json = content_json::jsonb || '{"classes":[{"voucherTemplateId":1,
                    "rules":[{"fields":[{"voucherFieldCode":"AMT","valueMethod":"MAPPING","mappingDefId":1,
                    "symbol":"+1","concatOrder":0}]}]}]}'::jsonb
                WHERE config_type = 'accounting_event' AND config_id = ?
                """, eventId);
        String bizNo = "ORD-RC-MAP-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        postForward(targetId, subjectId, "100.00", "100.00");

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(row.diffTypes()).containsExactly("AMOUNT_RULE_UNSUPPORTED");
        // 提示项不判差异也不判一致（提示项过滤可见）
        assertThat(rows(null, "AMOUNT_RULE_UNSUPPORTED", 1, 20)).hasSize(1);

        // 多段拼接：金额字段配两行取值（同一规则行数 >1）→ 提示项
        jdbc.update("""
                UPDATE rule_release SET content_json = content_json::jsonb || '{"classes":[{"voucherTemplateId":1,
                    "rules":[{"fields":[{"voucherFieldCode":"AMT","valueMethod":"SOURCE_FIELD","sourceField":"amount",
                    "symbol":"+1","concatOrder":0},{"voucherFieldCode":"AMT","valueMethod":"CONSTANT","constantValue":"2",
                    "symbol":"+1","concatOrder":1}]}]}]}'::jsonb
                WHERE config_type = 'accounting_event' AND config_id = ?
                """, eventId);
        String bizNo2 = "ORD-RC-CONCAT-" + uuid();
        long targetId2 = createOrder(bizNo2, "100.00", "CNY", "GENERATED");
        postForward(targetId2, subjectId, "100.00", "100.00");
        ReconciliationRow multi = byBizNo(rows(null, null, 1, 20), bizNo2);
        assertThat(multi.diffTypes()).containsExactly("AMOUNT_RULE_UNSUPPORTED");
    }

    // ------------------------------------------------------------- 结构差异五类

    @Test
    void 缺凭证_状态GENERATED但无有效正向凭证() {
        String bizNo = "ORD-RC-MISS-" + uuid();
        createOrder(bizNo, "100.00", "CNY", "GENERATED");
        // 不种凭证（正常不可能：状态 GENERATED 而无有效正向凭证）

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(row.diffTypes()).containsExactly("MISSING_VOUCHER");
        assertThat(row.voucherNo()).isNull();
        assertThat(row.voucherValue()).isNull();
    }

    @Test
    void 重复有效正向凭证() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-RC-DUP-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        postForward(targetId, subjectId, "100.00", "100.00");
        // 绕开 uk_voucher_record_event（event_id 不同）直插第二张有效正向凭证，模拟重复形态
        jdbc.update("""
                INSERT INTO voucher (voucher_no, voucher_family, accounting_date, accounting_month,
                                     review_status, effective_status, reversal_status, source_type, entry_kind,
                                     summary, target_record_id, event_id, rule_release_id, created_by)
                VALUES ('SYS-DUP-' || ?, 'SYS', DATE '2099-01-15', '209901', 'NOT_REQUIRED', 'EFFECTIVE',
                        'NONE', 'SYSTEM', 'NORMAL', '重复夹具', ?, ?, ?, 'it-core')
                """, uuid(), targetId, eventId + 1, releaseIdOf());
        long dup = jdbc.queryForObject(
                "SELECT id FROM voucher WHERE voucher_no LIKE 'SYS-DUP-%'", Long.class);
        jdbc.update("""
                INSERT INTO entry_line (voucher_id, line_no, subject_id, subject_code, subject_name,
                                        direction, amount, currency, target_record_id, rule_release_id)
                VALUES (?, 1, ?, 'RC-SNAP', '对账科目', 'DEBIT', 100.00, 'CNY', ?, ?),
                       (?, 2, ?, 'RC-SNAP', '对账科目', 'CREDIT', 100.00, 'CNY', ?, ?)
                """, dup, subjectId, targetId, releaseIdOf(), dup, subjectId, targetId, releaseIdOf());

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(row.diffTypes()).contains("DUPLICATE_VOUCHER");
    }

    @Test
    void 红冲互链缺失_冲销凭证互链为空() {
        long subjectId = insertSubject("RC" + uuid());
        // B 侧取消记录 + 无互链冲销凭证（reversal_of_voucher_id 为 NULL → 互链缺失差异）；
        // 冲销凭证带 target_record_id（B 侧记录）直连锚点行
        String cancelNo = "ORD-RC-LINK-C-" + uuid();
        long cancelId = createOrder(cancelNo, "100.00", "CNY", "NEW");
        jdbc.update("""
                INSERT INTO voucher (voucher_no, voucher_family, accounting_date, accounting_month,
                                     review_status, effective_status, reversal_status, source_type, entry_kind,
                                     summary, target_record_id, event_id, rule_release_id, created_by)
                VALUES ('SYS-LINK-' || ?, 'SYS', DATE '2099-02-10', '209902', 'NOT_REQUIRED', 'EFFECTIVE',
                        'NONE', 'SYSTEM', 'REVERSAL', '无互链红冲', ?, ?, ?, 'it-core')
                """, uuid(), cancelId, eventId, releaseIdOf());
        long broken = jdbc.queryForObject(
                "SELECT id FROM voucher WHERE voucher_no LIKE 'SYS-LINK-%'", Long.class);
        jdbc.update("""
                INSERT INTO entry_line (voucher_id, line_no, subject_id, subject_code, subject_name,
                                        direction, amount, currency, target_record_id, rule_release_id)
                VALUES (?, 1, ?, 'RC-SNAP', '对账科目', 'DEBIT', -100.00, 'CNY', ?, ?),
                       (?, 2, ?, 'RC-SNAP', '对账科目', 'CREDIT', -100.00, 'CNY', ?, ?)
                """, broken, subjectId, cancelId, releaseIdOf(), broken, subjectId, cancelId, releaseIdOf());

        ReconciliationRow cancelRow = byBizNo(rows(null, null, 1, 20), cancelNo);
        assertThat(cancelRow.diffTypes()).contains("REVERSAL_LINK_MISSING");

        // 互链指向存在但已回滚（非有效）的原凭证 → 仍判互链缺失；
        // 冲销凭证按 target_record_id 归 cancel 行（对账以正向记录为锚点），
        // cancel 行的冲销互链检查以本页凭证全集判定原凭证有效性
        String bizNo = "ORD-RC-LINK2-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        long original = postForward(targetId, subjectId, "100.00", "100.00");
        jdbc.update("UPDATE voucher SET effective_status = 'ROLLED_BACK' WHERE id = ?", original);
        jdbc.update("UPDATE voucher SET reversal_of_voucher_id = ? WHERE id = ?", original, broken);
        // 原凭证回滚 → LINK2 行无有效正向凭证（MISSING_VOUCHER）且标注已回滚；
        // broken 归 cancel 行：互链指向已回滚（非有效）原凭证 → cancel 行互链缺失
        ReconciliationRow rolledBackRow = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(rolledBackRow.rolledBack()).isTrue();
        assertThat(rolledBackRow.diffTypes()).contains("MISSING_VOUCHER");
        ReconciliationRow cancelAgain = byBizNo(rows(null, null, 1, 20), cancelNo);
        assertThat(cancelAgain.diffTypes()).contains("REVERSAL_LINK_MISSING");
    }

    @Test
    void 币种不一致_分录币种不等于目标行currency() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-RC-CUR-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        // 分录 USD ≠ 目标行 currency CNY（直插分录改币种——posting 服务分录币种入参可控）
        postForward(targetId, subjectId, "100.00", "100.00");
        jdbc.update("UPDATE entry_line SET currency = 'USD' WHERE target_record_id = ?", targetId);

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(row.diffTypes()).contains("CURRENCY_MISMATCH");
    }

    @Test
    void 借贷不平_数据库触发器兜底下正常不出现_平凭证不产生UNBALANCED() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-RC-BAL-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        postForward(targetId, subjectId, "100.00", "100.00");

        // 借贷不平差异类型为防御性检查（V29 DEFERRED 约束触发器在提交时兜底，
        // 一切绕过应用写入的不平路径均被数据库拒绝——出现即 S1）。
        // IT 断言口径：平衡凭证不产生 UNBALANCED；该差异类型行渲染由 ControllerTest 契约覆盖。
        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(row.diffTypes()).doesNotContain("UNBALANCED");
        assertThat(row.debitAmount()).isEqualTo("100.00");
        assertThat(row.creditAmount()).isEqualTo("100.00");
        assertThat(row.netAmount()).isEqualTo("0.00");
    }

    // ------------------------------------------------------------- 状态展示与手工凭证

    @Test
    void NEW与GENERATED_ERROR状态呈现_不以差异0伪装闭环() {
        String bizNoNew = "ORD-RC-NEW-" + uuid();
        createOrder(bizNoNew, "100.00", "CNY", "NEW");
        String bizNoErr = "ORD-RC-ERR-" + uuid();
        createOrder(bizNoErr, "100.00", "CNY", "GENERATED_ERROR");

        ReconciliationRow new_ = byBizNo(rows(null, null, 1, 20), bizNoNew);
        assertThat(new_.accountingStatus()).isEqualTo("NEW");
        assertThat(new_.accountingStatusLabel()).isEqualTo("未生成");
        assertThat(new_.diffTypes()).isEmpty();
        assertThat(new_.voucherNo()).isNull();
        assertThat(new_.netAmount()).isEqualTo("0.00");

        ReconciliationRow err = byBizNo(rows(null, null, 1, 20), bizNoErr);
        assertThat(err.accountingStatus()).isEqualTo("GENERATED_ERROR");
        assertThat(err.accountingStatusLabel()).isEqualTo("生成失败");
        assertThat(err.diffTypes()).isEmpty();
    }

    @Test
    void 已回滚凭证行标注已回滚() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-RC-RB-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "NEW");
        long voucherId = postForward(targetId, subjectId, "100.00", "100.00");
        // 回滚：凭证 ROLLED_BACK + 投影反向 + 状态回 NEW
        jdbc.update("UPDATE voucher SET effective_status = 'ROLLED_BACK' WHERE id = ?", voucherId);
        projectionService.reverse(voucherId, Map.of("AMT", "100.00"));

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(row.rolledBack()).isTrue();
        assertThat(row.accountingStatus()).isEqualTo("NEW");
        // 已回滚不出有效正向凭证号（不伪装闭环）
        assertThat(row.voucherNo()).isNull();
        assertThat(row.voucherValue()).isNull();
    }

    @Test
    void 手工凭证归财务自录来源域_不做跳B比对() {
        long subjectId = insertSubject("RC" + uuid());
        postManual(JAN_DATE, subjectId, "500.00");

        List<ReconciliationRow> all = rows(null, null, 1, 20);
        ReconciliationRow manual = all.stream().filter(ReconciliationRow::manualVoucher).findFirst()
                .orElseThrow(() -> new AssertionError("缺少手工凭证行"));
        assertThat(manual.accountingStatusLabel()).isEqualTo("财务自录");
        assertThat(manual.createdBy()).isEqualTo(OPERATOR);
        assertThat(manual.reviewStatus()).isEqualTo("PENDING");
        assertThat(manual.voucherNo()).isNotNull();
        // 未复核（PENDING+INACTIVE）：不进有效口径（红线 2）
        assertThat(manual.debitAmount()).isEqualTo("0.00");
        assertThat(manual.creditAmount()).isEqualTo("0.00");
        assertThat(manual.diffTypes()).isEmpty();
        assertThat(manual.targetRecordId()).isNull();
        assertThat(manual.bizNo()).isNull();
    }

    // ------------------------------------------------------------- 分页、筛选与超限

    @Test
    void 分页与bizNo筛选_参数校验() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-RC-PG-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        postForward(targetId, subjectId, "100.00", "100.00");
        createOrder("ORD-RC-PG2-" + uuid(), "50.00", "CNY", "NEW");

        PageResponse<ReconciliationRow> page = service.page(eventId, "2099-01-01", "2099-01-31",
                null, null, null, 1, 1);
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.list()).hasSize(1);

        // bizNo 精确
        assertThat(service.page(eventId, "2099-01-01", "2099-01-31", bizNo, null, null, 1, 20).total()).isEqualTo(1);

        // 参数校验：跨度 >31 天 / 颠倒 / 非法日期 / 非法 diffType / 非法分页
        assertThatThrownBy(() -> service.page(eventId, "2099-01-01", "2099-02-28", null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_RANGE_TOO_WIDE"));
        assertThatThrownBy(() -> service.page(eventId, "2099-01-31", "2099-01-01", null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_RANGE_REVERSED"));
        assertThatThrownBy(() -> service.page(eventId, "2099/01/01", null, null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_DATE_INVALID"));
        assertThatThrownBy(() -> service.page(eventId, "2099-01-01", "2099-01-31", null, "NO_SUCH", null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_DIFF_TYPE_INVALID"));
        assertThatThrownBy(() -> service.page(eventId, "2099-01-01", "2099-01-31", null, null, null, 0, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_PAGE_INVALID"));
        // 恰好 31 天不拒绝
        assertThat(service.page(eventId, "2099-01-01", "2099-01-31", null, null, null, 1, 20)).isNotNull();
    }

    @Test
    void 事件无冻结快照返回404() {
        assertThatThrownBy(() -> service.page(999999L, "2099-01-01", "2099-01-31", null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_EVENT_NOT_FROZEN"));
    }
}
