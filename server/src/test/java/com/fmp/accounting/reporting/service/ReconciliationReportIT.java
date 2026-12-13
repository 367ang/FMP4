package com.fmp.accounting.reporting.service;

import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryKind;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.ReversalCommand;
import com.fmp.accounting.posting.domain.ReversalResult;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherFamily;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.posting.service.VoucherReversalService;
import com.fmp.accounting.posting.service.VoucherPostingService;
import com.fmp.accounting.reporting.api.ReconciliationDiffItem;
import com.fmp.accounting.reporting.api.ReconciliationRow;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import org.junit.jupiter.api.AfterEach;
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
    private VoucherReversalService reversalService;
    @Autowired
    private ReconciliationReportService service;

    @BeforeEach
    void cleanAndSeedEvent() {
        jdbc.update("DELETE FROM target_record_history");
        jdbc.update("DELETE FROM tgt_pay_order");
        jdbc.update("DELETE FROM target_record WHERE target_type = 'PAY_ORDER'");
        // 事件 ID 随机基数；残留快照（rule_release 不随夹具清理）撞 uk_rule_release_version 时
        // 先删旧快照再种（本 IT 独占该随机事件线）
        eventId = 996000L + (uuid().hashCode() & 0xffff);
        jdbc.update("DELETE FROM rule_release WHERE config_type = 'accounting_event' AND config_id = ?", eventId);
        jdbc.update("DELETE FROM rule_release WHERE config_type = 'data_rule' AND config_id = ?", eventId);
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

    // ------------------------------------------------------------- 跳 A 夹具（工单 13）

    /**
     * 数据规则冻结快照（rule_release，config_type='data_rule'，content_json.fields[] 内联
     * data_rule_field 行）：amount ← SOURCE_FIELD "amount"（symbol 可指定）、
     * currency ← SOURCE_FIELD "currency"；返回 release_id 供 target_record_history 引用。
     * 版本号取同配置线 max+1（uk_rule_release_version 兜底，同事件可多次种子）。
     */
    private long seedDataRuleRelease(String amountSource, String sourceType, String constantValue, String symbol) {
        String amountFieldJson = switch (sourceType) {
            case "CONSTANT" -> "{\"targetField\":\"amount\",\"sourceType\":\"CONSTANT\",\"constantValue\":\"%s\",\"symbol\":\"%s\"}"
                    .formatted(constantValue, symbol);
            case "MAPPING" -> "{\"targetField\":\"amount\",\"sourceType\":\"MAPPING\",\"mappingDefId\":1,\"symbol\":\"%s\"}"
                    .formatted(symbol);
            default -> "{\"targetField\":\"amount\",\"sourceType\":\"SOURCE_FIELD\",\"sourceFieldCode\":\"%s\",\"symbol\":\"%s\"}"
                    .formatted(amountSource, symbol);
        };
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'data_rule', ?, COALESCE(MAX(version_no), 0) + 1,
                       (jsonb_build_object('code', 'DR-RC-' || ?, 'targetType', 'PAY_ORDER', 'updateExisting', false,
                           'fields', jsonb_build_array(?::jsonb,
                             jsonb_build_object('targetField', 'currency', 'sourceType', 'SOURCE_FIELD',
                                                'sourceFieldCode', 'currency', 'symbol', '+1'))))::text::jsonb,
                       '{}'::jsonb,
                       'dr-rc-hash', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'data_rule' AND config_id = ?
                """, eventId, eventId, amountFieldJson, eventId);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_type = 'data_rule' AND config_id = ?",
                Long.class, eventId);
    }

    /**
     * 来源接口行 + 目标处理历史（跳 A 完整链路）：interface_line.line_values 的 amount/currency
     * 与 target_record.source_line_id 指向该行，历史行 INSERT 记录该 data_rule 快照版本
     * （跳 A 按最近一次历史行求值）。返回接口行 ID。
     *
     * <p>头 source_system 用 'it-core-hop-a'（与基类夹具 'it-core' 区分）：基类清理会给
     * 「PAY_ORDER + it-core 且无行」的头补夹具行（撞 uk_interface_line_source 唯一键），
     * 本夹具子类 @AfterEach 先于基类执行、先清自己的接口行链即可避免。
     */
    private long seedSourceLineAndHistory(long targetId, String bizNo, String lineAmount,
                                          String lineCurrency, long dataRuleReleaseId) {
        String idemKey = "RC-HOP-A-" + uuid();
        String recordKey = "RC|PAY_ORDER|" + bizNo;
        jdbc.update("""
                INSERT INTO ingest_request (source_system, interface_code, idempotency_key,
                                            payload_hash, payload, status)
                VALUES ('it-core-hop-a', 'PAY_ORDER', ?, 'rc-hop-a-hash', '{}'::jsonb, 'SYNCED')
                """, idemKey);
        long requestId = jdbc.queryForObject(
                "SELECT id FROM ingest_request WHERE idempotency_key = ?", Long.class, idemKey);
        // 头 id 经 RETURNING 取真实主键：不能拿 ingest_request.id 当 header_id——
        // 两表序列在共享库上会漂移，仅对齐时恰好可过（长期库上 FK 违约）
        long headerId = jdbc.queryForObject("""
                INSERT INTO interface_header (request_id, interface_code, source_system, header_values, status)
                VALUES (?, 'PAY_ORDER', 'it-core-hop-a', '{}'::jsonb, 'SYNCED')
                RETURNING id
                """, Long.class, requestId);
        jdbc.update("""
                INSERT INTO interface_line (header_id, interface_code, line_no, biz_no, source_record_key,
                                            line_payload, line_values, status)
                VALUES (?, 'PAY_ORDER', 1, ?, ?,
                        jsonb_build_object('bizNo', ?::text, 'amount', ?::text, 'currency', ?::text),
                        jsonb_build_object('bizNo', ?::text, 'amount', ?::text, 'currency', ?::text),
                        'SYNCED')
                """, headerId, bizNo, recordKey, bizNo, lineAmount, lineCurrency,
                bizNo, lineAmount, lineCurrency);
        long lineId = jdbc.queryForObject(
                "SELECT id FROM interface_line WHERE source_record_key = ?", Long.class, recordKey);
        jdbc.update("UPDATE target_record SET source_line_id = ? WHERE id = ?", lineId, targetId);
        jdbc.update("""
                INSERT INTO target_record_history (target_record_id, source_version, operation,
                                                   input_line_hash, rule_release_id, data_rule_id)
                VALUES (?, 1, 'INSERT', ?, ?, ?)
                """, targetId, "hash-" + uuid(), dataRuleReleaseId, eventId);
        return lineId;
    }

    /** 本夹具自建的跳 A 接口行链（先于基类 @AfterEach 清理，防基类补行撞唯一键） */
    @AfterEach
    void cleanHopAFixtures() {
        // 按引用序清（照基类 cleanAll 顺序，基类 @AfterEach 幂等重清）：
        // 投影 → 历史 → 分录 → 凭证 → 目标 → 接口行链
        jdbc.update("DELETE FROM projection_ledger");
        jdbc.update("DELETE FROM entry_daily_summary");
        jdbc.update("DELETE FROM subject_daily_activity");
        jdbc.update("DELETE FROM target_record_history");
        jdbc.update("DELETE FROM entry_line");
        jdbc.update("DELETE FROM voucher");
        jdbc.update("DELETE FROM tgt_pay_order");
        jdbc.update("DELETE FROM tgt_pay_order_cancel");
        jdbc.update("DELETE FROM target_record");
        jdbc.update("""
                DELETE FROM interface_line WHERE header_id IN (
                    SELECT h.id FROM interface_header h WHERE h.source_system = 'it-core-hop-a')
                """);
        jdbc.update("DELETE FROM interface_header WHERE source_system = 'it-core-hop-a'");
        jdbc.update("DELETE FROM ingest_request WHERE source_system = 'it-core-hop-a'");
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
        return service.page(eventId, "2099-01-01", "2099-01-31", bizNo, null, null, diffType, null,
                page, size).list();
    }

    private static ReconciliationRow byBizNo(List<ReconciliationRow> rows, String bizNo) {
        return rows.stream().filter(r -> bizNo.equals(r.bizNo())).findFirst()
                .orElseThrow(() -> new AssertionError("缺少 bizNo=" + bizNo + " 行"));
    }

    /** 行差异类型码提取（diffTypes 为对象项，含 advisory 标志） */
    private static List<String> typesOf(ReconciliationRow row) {
        return row.diffTypes().stream().map(ReconciliationDiffItem::type).toList();
    }

    /** 提示项标志提取（advisory 由后端单源判定） */
    private static List<Boolean> advisoriesOf(ReconciliationRow row) {
        return row.diffTypes().stream().map(ReconciliationDiffItem::advisory).toList();
    }

    // ------------------------------------------------------------- 跳 B

    @Test
    void 一借一贷差异为0_红冲后发生核对仍为0净额为0() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-RC-OK-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        long postForwardId = postForward(targetId, subjectId, "100.00", "100.00");

        // 红冲前：净额 = 正向净发生（借 100 − 贷 100 = 0，借/贷合计各 100 = 业务金额口径）
        ReconciliationRow before = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(before.debitAmount()).isEqualTo("100.00");
        assertThat(before.creditAmount()).isEqualTo("100.00");
        assertThat(before.netAmount()).isEqualTo("0.00");

        ReconciliationRow row = before;
        assertThat(row.anchorValue()).isEqualTo("100.00");
        assertThat(row.voucherValue()).isEqualTo("100.00");
        assertThat(row.debitAmount()).isEqualTo("100.00");
        assertThat(row.creditAmount()).isEqualTo("100.00");
        assertThat(row.netAmount()).isEqualTo("0.00");
        // 无目标处理历史（直插目标记录）：跳 A 无法比对 → NO_SOURCE_HISTORY 提示项、业务值 null
        assertThat(row.businessValue()).isNull();
        assertThat(typesOf(row)).containsExactly("NO_SOURCE_HISTORY");
        assertThat(advisoriesOf(row)).containsExactly(true);
        assertThat(row.manualVoucher()).isFalse();

        // 红冲走 posting 真实冲销服务（复制取反 + 互链 + CAS 占用 + B 侧联动，非 UPDATE 伪造状态）：
        // 红冲日期 JAN_DATE 与正向同月 → 同期红冲对提示项并存
        ReversalResult result = reversalService.reverse(new ReversalCommand(
                postForwardId, JAN_DATE, OPERATOR, "rev-" + uuid(), null, null, null));
        assertThat(result.reversalVoucherId()).isPositive();

        ReconciliationRow reversed = byBizNo(rows(null, null, 1, 20), bizNo);
        // 发生核对仍 0 差异（跳 B 对正向凭证；冲销凭证不重算）；互链有效不标差异；
        // 同期红冲对为提示项（不计异常）；直插数据无处理历史 → 跳 A 提示项并存
        assertThat(typesOf(reversed)).containsExactly("SAME_PERIOD_REVERSAL_PAIR", "NO_SOURCE_HISTORY");
        assertThat(reversed.accountingStatus()).isEqualTo("REV_GENERATED");
        assertThat(reversed.accountingStatusLabel()).isEqualTo("已红冲");
        // 净额展示（§9.2-2）：正向 100 + 冲销 -100 → 借贷合计各回 0、净额 0（真实计算）
        assertThat(reversed.debitAmount()).isEqualTo("0.00");
        assertThat(reversed.creditAmount()).isEqualTo("0.00");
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
        // 直插数据无处理历史 → 跳 A 标 NO_SOURCE_HISTORY 提示项；跳 B 阻断差异与提示项并存
        assertThat(typesOf(row)).containsExactly("TARGET_VOUCHER_MISMATCH", "NO_SOURCE_HISTORY");
        assertThat(advisoriesOf(row)).containsExactly(false, true);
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
        // 跳 B（MAPPING）+ 跳 A（无历史）两个提示项并存
        assertThat(typesOf(row)).containsExactly("AMOUNT_RULE_UNSUPPORTED", "NO_SOURCE_HISTORY");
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
        assertThat(typesOf(multi)).containsExactly("AMOUNT_RULE_UNSUPPORTED", "NO_SOURCE_HISTORY");
    }

    // ------------------------------------------------------------- 跳 A（工单 13）

    @Test
    void 跳A一致_业务值与币种随行_无差异() {
        long subjectId = insertSubject("RC" + uuid());
        long dataRuleReleaseId = seedDataRuleRelease("amount", "SOURCE_FIELD", null, "+1");
        String bizNo = "ORD-HA-OK-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        seedSourceLineAndHistory(targetId, bizNo, "100.00", "CNY", dataRuleReleaseId);
        postForward(targetId, subjectId, "100.00", "100.00");

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        // 跳 A 一致：业务值 = line_values[amount] × +1 = 100.00、无差异
        assertThat(typesOf(row)).isEmpty();
        assertThat(row.businessValue()).isEqualTo("100.00");
        assertThat(row.anchorValue()).isEqualTo("100.00");
        assertThat(row.voucherValue()).isEqualTo("100.00");
        // 差额 = 业务值 − 账务值 = 0
        assertThat(row.varianceAmount()).isEqualTo("0.00");
        // 币种两列：接口币种（数据规则 currency 映射）+ 目标币种
        assertThat(row.businessCurrency()).isEqualTo("CNY");
        assertThat(row.anchorCurrency()).isEqualTo("CNY");
    }

    @Test
    void 跳A不一致_改接口行金额_标IFACE_TARGET_MISMATCH且差额正确() {
        long subjectId = insertSubject("RC" + uuid());
        long dataRuleReleaseId = seedDataRuleRelease("amount", "SOURCE_FIELD", null, "+1");
        String bizNo = "ORD-HA-MM-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        seedSourceLineAndHistory(targetId, bizNo, "100.00", "CNY", dataRuleReleaseId);
        postForward(targetId, subjectId, "100.00", "100.00");
        // 插数后改接口行金额（模拟上游报文与目标层不一致）：期望 80 ≠ 目标列 100
        jdbc.update("UPDATE interface_line SET line_values = jsonb_set(line_values, '{amount}', '\"80.00\"') "
                + "WHERE id = (SELECT source_line_id FROM target_record WHERE id = ?)", targetId);

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        // 跳 A 与跳 B 差异类型分开：跳 A 不一致不误标 TARGET_VOUCHER_MISMATCH
        assertThat(typesOf(row)).containsExactly("IFACE_TARGET_MISMATCH");
        assertThat(advisoriesOf(row)).containsExactly(false);
        assertThat(row.businessValue()).isEqualTo("80.00");
        assertThat(row.anchorValue()).isEqualTo("100.00");
        assertThat(row.voucherValue()).isEqualTo("100.00");
        // 差额 = 业务值 − 账务值 = 80 − 100 = −20
        assertThat(row.varianceAmount()).isEqualTo("-20.00");

        // 差异类型过滤
        assertThat(rows(null, "IFACE_TARGET_MISMATCH", 1, 20)).hasSize(1);
        assertThat(rows(null, "TARGET_VOUCHER_MISMATCH", 1, 20)).isEmpty();
    }

    @Test
    void 跳A常量与负号符号_按快照求值() {
        long subjectId = insertSubject("RC" + uuid());
        // CONSTANT 88.00、symbol '-1' → 期望 = −88 ≠ 目标 100 → 不一致（符号参与求值）
        long dataRuleReleaseId = seedDataRuleRelease(null, "CONSTANT", "88.00", "-1");
        String bizNo = "ORD-HA-CONST-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        seedSourceLineAndHistory(targetId, bizNo, "100.00", "CNY", dataRuleReleaseId);
        postForward(targetId, subjectId, "100.00", "100.00");

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(typesOf(row)).containsExactly("IFACE_TARGET_MISMATCH");
        assertThat(row.businessValue()).isEqualTo("-88.00");

        // 同值常量 +1 → 一致、业务值 = 常量
        String bizNoOk = "ORD-HA-CONST2-" + uuid();
        long dataRuleOk = seedDataRuleRelease(null, "CONSTANT", "55.00", "+1");
        long targetIdOk = createOrder(bizNoOk, "55.00", "CNY", "GENERATED");
        seedSourceLineAndHistory(targetIdOk, bizNoOk, "55.00", "CNY", dataRuleOk);
        postForward(targetIdOk, subjectId, "55.00", "55.00");
        ReconciliationRow ok = byBizNo(rows(null, null, 1, 20), bizNoOk);
        assertThat(typesOf(ok)).isEmpty();
        assertThat(ok.businessValue()).isEqualTo("55.00");
    }

    @Test
    void 无目标处理历史_标NO_SOURCE_HISTORY提示项_业务值为null() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-HA-NOHIS-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        postForward(targetId, subjectId, "100.00", "100.00");

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(typesOf(row)).containsExactly("NO_SOURCE_HISTORY");
        assertThat(advisoriesOf(row)).containsExactly(true);
        assertThat(row.businessValue()).isNull();
        assertThat(row.varianceAmount()).isNull();
        // 无法比对不算差异：按提示项过滤可见
        assertThat(rows(null, "NO_SOURCE_HISTORY", 1, 20)).hasSize(1);
        assertThat(rows(null, "IFACE_TARGET_MISMATCH", 1, 20)).isEmpty();
    }

    @Test
    void 跳A取最近一次历史行_更正后按新版本求值() {
        long subjectId = insertSubject("RC" + uuid());
        long v1ReleaseId = seedDataRuleRelease("amount", "SOURCE_FIELD", null, "+1");
        String bizNo = "ORD-HA-CORR-" + uuid();
        long targetId = createOrder(bizNo, "70.00", "CNY", "GENERATED");
        seedSourceLineAndHistory(targetId, bizNo, "70.00", "CNY", v1ReleaseId);
        postForward(targetId, subjectId, "70.00", "70.00");

        // 更正链：接口行金额改 75.00 + 新 data_rule 快照 + CORRECTION 历史行（created_at 更晚）
        jdbc.update("UPDATE interface_line SET line_values = jsonb_set(line_values, '{amount}', '\"75.00\"') "
                + "WHERE id = (SELECT source_line_id FROM target_record WHERE id = ?)", targetId);
        long v2ReleaseId = seedDataRuleRelease("amount", "SOURCE_FIELD", null, "+1");
        jdbc.update("""
                INSERT INTO target_record_history (target_record_id, source_version, operation,
                                                   input_line_hash, rule_release_id, data_rule_id, created_at)
                VALUES (?, 2, 'CORRECTION', ?, ?, ?, now() + interval '1 minute')
                """, targetId, "hash-" + uuid(), v2ReleaseId, eventId);

        // 跳 A 取 created_at 最大的历史行（CORRECTION → v2 快照，仍是 SOURCE_FIELD amount），
        // 期望 75 ≠ 目标 70 → 不一致（证明按最近历史行求值）
        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(typesOf(row)).containsExactly("IFACE_TARGET_MISMATCH");
        assertThat(row.businessValue()).isEqualTo("75.00");
        assertThat(row.anchorValue()).isEqualTo("70.00");
    }

    @Test
    void 跳A_MAPPING金额规则_标AMOUNT_RULE_UNSUPPORTED提示项() {
        long subjectId = insertSubject("RC" + uuid());
        long dataRuleReleaseId = seedDataRuleRelease(null, "MAPPING", null, "+1");
        String bizNo = "ORD-HA-MAP-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        seedSourceLineAndHistory(targetId, bizNo, "100.00", "CNY", dataRuleReleaseId);
        postForward(targetId, subjectId, "100.00", "100.00");

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        assertThat(typesOf(row)).containsExactly("AMOUNT_RULE_UNSUPPORTED");
        assertThat(advisoriesOf(row)).containsExactly(true);
        assertThat(row.businessValue()).isNull();
        assertThat(rows(null, "AMOUNT_RULE_UNSUPPORTED", 1, 20)).hasSize(1);
    }

    // ------------------------------------------------------------- 同期红冲对（工单 13）

    @Test
    void 同期红冲对_同月正向与有效冲销并存_提示项净额0() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-HA-SRP-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        long forwardId = postForward(targetId, subjectId, "100.00", "100.00");
        // 真实红冲后把冲销日期移到同月（2099-01-20，与正向同在 2099-01）
        ReversalResult result = reversalService.reverse(new ReversalCommand(
                forwardId, FEB_DATE, OPERATOR, "rev-" + uuid(), null, null, null));
        jdbc.update("UPDATE voucher SET accounting_date = DATE '2099-01-20', accounting_month = '209901' "
                + "WHERE id = ?", result.reversalVoucherId());

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        // 提示项：可见、计数、不计异常（advisory=true）；互链有效无 REVERSAL_LINK_MISSING；
        // 直插数据无处理历史 → 跳 A 提示项并存
        assertThat(typesOf(row)).containsExactly("SAME_PERIOD_REVERSAL_PAIR", "NO_SOURCE_HISTORY");
        assertThat(advisoriesOf(row)).containsExactly(true, true);
        // 净额 0（真实计算）：同期全额红冲后净额为 0
        assertThat(row.debitAmount()).isEqualTo("0.00");
        assertThat(row.creditAmount()).isEqualTo("0.00");
        assertThat(row.netAmount()).isEqualTo("0.00");
        // 提示项过滤可见
        assertThat(rows(null, "SAME_PERIOD_REVERSAL_PAIR", 1, 20)).hasSize(1);
    }

    @Test
    void 跨月冲销_无同期红冲对提示项() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-HA-CROSS-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        long forwardId = postForward(targetId, subjectId, "100.00", "100.00");
        // 跨月冲销（红冲日期 2099-02-10，正向在 2099-01）——posting 真实夹具默认 FEB_DATE
        long reversalId = reversalService.reverse(new ReversalCommand(
                forwardId, FEB_DATE, OPERATOR, "rev-" + uuid(), null, null, null)).reversalVoucherId();
        assertThat(jdbc.queryForObject(
                "SELECT accounting_month FROM voucher WHERE id = ?", String.class, reversalId))
                .isEqualTo("209902");

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        // 跨月冲销不构成同期红冲对；仅 NO_SOURCE_HISTORY 提示项
        assertThat(typesOf(row)).containsExactly("NO_SOURCE_HISTORY");
        assertThat(rows(null, "SAME_PERIOD_REVERSAL_PAIR", 1, 20)).isEmpty();
    }


    // ------------------------------------------------------------- 结构差异五类

    @Test
    void 缺凭证_状态GENERATED但无有效正向凭证() {
        String bizNo = "ORD-RC-MISS-" + uuid();
        createOrder(bizNo, "100.00", "CNY", "GENERATED");
        // 不种凭证（正常不可能：状态 GENERATED 而无有效正向凭证）

        ReconciliationRow row = byBizNo(rows(null, null, 1, 20), bizNo);
        // 直插数据无处理历史：结构差异（阻断）+ 跳 A 提示项并存
        assertThat(typesOf(row)).containsExactly("MISSING_VOUCHER", "NO_SOURCE_HISTORY");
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
        assertThat(typesOf(row)).contains("DUPLICATE_VOUCHER");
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
        assertThat(typesOf(cancelRow)).contains("REVERSAL_LINK_MISSING");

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
        assertThat(typesOf(rolledBackRow)).contains("MISSING_VOUCHER");
        ReconciliationRow cancelAgain = byBizNo(rows(null, null, 1, 20), cancelNo);
        assertThat(typesOf(cancelAgain)).contains("REVERSAL_LINK_MISSING");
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
        assertThat(typesOf(row)).contains("CURRENCY_MISMATCH");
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
        assertThat(typesOf(row)).doesNotContain("UNBALANCED");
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
        // 直插数据无处理历史：跳 A 提示项（状态性事实仍不以差异表达，§9.2-4）
        assertThat(typesOf(new_)).containsExactly("NO_SOURCE_HISTORY");
        assertThat(new_.voucherNo()).isNull();
        assertThat(new_.netAmount()).isEqualTo("0.00");

        ReconciliationRow err = byBizNo(rows(null, null, 1, 20), bizNoErr);
        assertThat(err.accountingStatus()).isEqualTo("GENERATED_ERROR");
        assertThat(err.accountingStatusLabel()).isEqualTo("生成失败");
        assertThat(typesOf(err)).containsExactly("NO_SOURCE_HISTORY");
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
                null, null, null, null, null, 1, 1);
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.list()).hasSize(1);

        // bizNo 精确
        assertThat(service.page(eventId, "2099-01-01", "2099-01-31", bizNo, null, null, null, null, 1, 20).total()).isEqualTo(1);

        // 参数校验：跨度 >31 天 / 颠倒 / 非法日期 / 非法 diffType / 非法分页
        assertThatThrownBy(() -> service.page(eventId, "2099-01-01", "2099-02-28", null, null, null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_RANGE_TOO_WIDE"));
        assertThatThrownBy(() -> service.page(eventId, "2099-01-31", "2099-01-01", null, null, null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_RANGE_REVERSED"));
        assertThatThrownBy(() -> service.page(eventId, "2099/01/01", "2099-01-31", null, null, null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_DATE_INVALID"));
        // 期间必填：任一端缺失 → 400 REPORT_QUERY_PERIOD_REQUIRED（B 端第五轮 Q14，删除缺省填当月分支）
        assertThatThrownBy(() -> service.page(eventId, null, null, null, null, null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_QUERY_PERIOD_REQUIRED"));
        assertThatThrownBy(() -> service.page(eventId, "2099-01-01", null, null, null, null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_QUERY_PERIOD_REQUIRED"));
        assertThatThrownBy(() -> service.page(eventId, "2099-01-01", "2099-01-31", null, null, null, "NO_SUCH", null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_DIFF_TYPE_INVALID"));
        assertThatThrownBy(() -> service.page(eventId, "2099-01-01", "2099-01-31", null, null, null, null, null, 0, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_PAGE_INVALID"));
        // 恰好 31 天不拒绝
        assertThat(service.page(eventId, "2099-01-01", "2099-01-31", null, null, null, null, null, 1, 20)).isNotNull();
    }

    @Test
    void 事件无冻结快照返回404() {
        assertThatThrownBy(() -> service.page(999999L, "2099-01-01", "2099-01-31", null, null, null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo("REPORT_EVENT_NOT_FROZEN"));
    }

    // ------------------------------------------------------------- 评审收口：合并分页与过滤、快照常量非法

    @Test
    void 合并分页跨页无重叠无丢失_total为合并总数() {
        long subjectId = insertSubject("RC" + uuid());
        // 3 锚点（NEW）+ 3 手工凭证 = 6 行；pageSize=4 → 两页
        for (int i = 0; i < 3; i++) {
            createOrder("ORD-RC-MP-" + i + "-" + uuid(), "10.00", "CNY", "NEW");
        }
        for (int i = 0; i < 3; i++) {
            postManual(JAN_DATE, subjectId, "50.00");
        }

        PageResponse<ReconciliationRow> page1 = service.page(eventId, "2099-01-01", "2099-01-31",
                null, null, null, null, null, 1, 4);
        PageResponse<ReconciliationRow> page2 = service.page(eventId, "2099-01-01", "2099-01-31",
                null, null, null, null, null, 2, 4);

        assertThat(page1.total()).isEqualTo(6);
        assertThat(page1.list()).hasSize(4);
        assertThat(page2.list()).hasSize(2);
        // 跨页无重叠（行键唯一：锚点 targetRecordId / 手工 voucherNo）
        List<String> keys1 = page1.list().stream().map(ReconciliationReportIT::rowKey).toList();
        List<String> keys2 = page2.list().stream().map(ReconciliationReportIT::rowKey).toList();
        assertThat(keys1.stream().distinct()).hasSize(4);
        assertThat(keys2.stream().distinct()).hasSize(2);
        assertThat(keys1).doesNotContainAnyElementsOf(keys2);
        // 无丢失：两页合计 = total
        assertThat(page1.list().size() + page2.list().size()).isEqualTo(6);
        // 两页合计手工行恰 3 条、锚点行恰 3 条
        long manualCount = page1.list().stream().filter(ReconciliationRow::manualVoucher).count()
                + page2.list().stream().filter(ReconciliationRow::manualVoucher).count();
        long anchorCount = page1.list().stream().filter(r -> !r.manualVoucher()).count()
                + page2.list().stream().filter(r -> !r.manualVoucher()).count();
        assertThat(manualCount).isEqualTo(3);
        assertThat(anchorCount).isEqualTo(3);
    }

    @Test
    void diffType过滤在分页之前_total收敛为过滤后行数() {
        long subjectId = insertSubject("RC" + uuid());
        // 1 行跳 B 不一致 + 2 行干净 = 3 行；过滤 TARGET_VOUCHER_MISMATCH → total=1、单页不空
        String bizNoDiff = "ORD-RC-DF-" + uuid();
        long targetDiff = createOrder(bizNoDiff, "100.00", "CNY", "GENERATED");
        postForward(targetDiff, subjectId, "90.00", "90.00");
        for (int i = 0; i < 2; i++) {
            String bizNo = "ORD-RC-DF2-" + i + "-" + uuid();
            long targetId = createOrder(bizNo, "50.00", "CNY", "GENERATED");
            postForward(targetId, subjectId, "50.00", "50.00");
        }

        PageResponse<ReconciliationRow> filtered = service.page(eventId, "2099-01-01", "2099-01-31",
                null, null, null, "TARGET_VOUCHER_MISMATCH", null, 1, 2);
        assertThat(filtered.total()).isEqualTo(1);
        assertThat(filtered.list()).hasSize(1);
        assertThat(typesOf(filtered.list().get(0))).contains("TARGET_VOUCHER_MISMATCH");

        // 第二页不存在（total=1、pageSize=2）——不可达行不出现
        PageResponse<ReconciliationRow> page2 = service.page(eventId, "2099-01-01", "2099-01-31",
                null, null, null, "TARGET_VOUCHER_MISMATCH", null, 2, 2);
        assertThat(page2.list()).isEmpty();
    }

    @Test
    void 快照常量非法返回422统一错误体() {
        long subjectId = insertSubject("RC" + uuid());
        String bizNo = "ORD-RC-BADCONST-" + uuid();
        long targetId = createOrder(bizNo, "100.00", "CNY", "GENERATED");
        long badReleaseId = badConstantRelease();
        // 凭证挂到常量非法的快照（CONSTANT 值非数字——冻结校验应已拦截，出现即快照缺陷）
        VoucherDraft draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL, JAN_DATE,
                "非法常量夹具 " + uuid(), null, targetId, eventId, badReleaseId, null, null, OPERATOR,
                List.of(rcLine(subjectId, Direction.DEBIT, "100.00", targetId, badReleaseId),
                        rcLine(subjectId, Direction.CREDIT, "100.00", targetId, badReleaseId)));
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));

        assertThatThrownBy(() -> service.page(eventId, "2099-01-01", "2099-01-31", null, null, null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("REPORT_SNAPSHOT_INVALID");
                    assertThat(e.getDetails()).containsEntry("voucherId", voucherId);
                    assertThat(e.getDetails()).containsEntry("field", "AMT");
                });
    }

    @Test
    void batchId筛选命中与不命中_仅作用于锚点行() {
        long subjectId = insertSubject("RC" + uuid());
        // 真实批次：postForward 不挂批次，直插 target_record.batch_id 模拟批次归属
        String bizNoHit = "ORD-RC-B1-" + uuid();
        long targetHit = createOrder(bizNoHit, "100.00", "CNY", "GENERATED");
        postForward(targetHit, subjectId, "100.00", "100.00");
        String bizNoMiss = "ORD-RC-B2-" + uuid();
        long targetMiss = createOrder(bizNoMiss, "50.00", "CNY", "NEW");
        long batchId = 880001L + (uuid().hashCode() & 0xfff);
        jdbc.update("UPDATE target_record SET batch_id = ? WHERE id = ?", batchId, targetHit);

        // 命中：仅该锚点行
        PageResponse<ReconciliationRow> hit = service.page(eventId, "2099-01-01", "2099-01-31",
                null, batchId, null, null, null, 1, 20);
        assertThat(hit.total()).isEqualTo(1);
        assertThat(hit.list().get(0).bizNo()).isEqualTo(bizNoHit);

        // 不命中：无该批次的行
        PageResponse<ReconciliationRow> miss = service.page(eventId, "2099-01-01", "2099-01-31",
                null, batchId + 1, null, null, null, 1, 20);
        assertThat(miss.total()).isZero();
        assertThat(miss.list()).isEmpty();
        assertThat(targetMiss).isPositive();
    }

    @Test
    void status筛选只含所选状态_total收敛() {
        long subjectId = insertSubject("RC" + uuid());
        // 三种状态各一行 + 1 手工凭证行（状态域不同、不受筛）
        String bizNoNew = "ORD-RC-S1-" + uuid();
        createOrder(bizNoNew, "10.00", "CNY", "NEW");
        String bizNoGen = "ORD-RC-S2-" + uuid();
        long targetGen = createOrder(bizNoGen, "20.00", "CNY", "GENERATED");
        postForward(targetGen, subjectId, "20.00", "20.00");
        String bizNoErr = "ORD-RC-S3-" + uuid();
        createOrder(bizNoErr, "30.00", "CNY", "GENERATED_ERROR");
        postManual(JAN_DATE, subjectId, "40.00");

        // NEW：total = 1 锚点行 + 1 手工行（手工凭证行状态域不同、不受 status 筛）
        PageResponse<ReconciliationRow> onlyNew = service.page(eventId, "2099-01-01", "2099-01-31",
                null, null, "NEW", null, null, 1, 20);
        assertThat(onlyNew.total()).isEqualTo(2);
        assertThat(onlyNew.list().stream().filter(r -> !r.manualVoucher())
                .map(ReconciliationRow::bizNo)).containsExactly(bizNoNew);
        assertThat(onlyNew.list().stream().filter(ReconciliationRow::manualVoucher).count()).isEqualTo(1);

        // GENERATED_ERROR：1 锚点行 + 1 手工行
        PageResponse<ReconciliationRow> onlyErr = service.page(eventId, "2099-01-01", "2099-01-31",
                null, null, "GENERATED_ERROR", null, null, 1, 20);
        assertThat(onlyErr.total()).isEqualTo(2);
        assertThat(onlyErr.list().stream().filter(r -> !r.manualVoucher())
                .map(ReconciliationRow::bizNo)).containsExactly(bizNoErr);

        // 手工凭证行不受 status 筛（状态域 MANUAL_SOURCE）：status=NEW 时不含手工行，
        // 无 status 时 4 行（3 锚点 + 1 手工）
        PageResponse<ReconciliationRow> all = service.page(eventId, "2099-01-01", "2099-01-31",
                null, null, null, null, null, 1, 20);
        assertThat(all.total()).isEqualTo(4);
        assertThat(all.list().stream().filter(ReconciliationRow::manualVoucher).count()).isEqualTo(1);

        // 非法状态 400
        assertThatThrownBy(() -> service.page(eventId, "2099-01-01", "2099-01-31",
                null, null, "NO_SUCH", null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_STATUS_INVALID"));
    }

    /** 行键：锚点 = T<id>、手工 = V<凭证号>（跨页重叠断言辅助） */
    private static String rowKey(ReconciliationRow row) {
        return row.manualVoucher() ? "V" + row.voucherNo() : "T" + row.targetRecordId();
    }

    /** 常量非法的金额字段快照（CONSTANT 值非数字——跳 B 求值时应 422 而非 500） */
    private long badConstantRelease() {
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', ?, COALESCE(MAX(version_no), 0) + 1,
                       '{"classes":[{"voucherTemplateId":1,"rules":[{"fields":[{"voucherFieldCode":"AMT",
                          "valueMethod":"CONSTANT","constantValue":"abc","symbol":"+1","concatOrder":0}]}]}]}'::jsonb,
                       '{"eventSource":{"id":1,"code":"ES-RC","sourceMode":"TARGET_TABLE",
                                       "targetType":"PAY_ORDER","baseView":"v_tgt_pay_order"},
                         "voucherTemplates":[{"id":1,"code":"T-RC","name":"对账凭证表","fields":[
                            {"field_code":"AMT","field_name":"金额","field_type":"DECIMAL","summary_method":"SUM",
                             "display_order":1}]}]}'::jsonb,
                       'rc-bad', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'accounting_event' AND config_id = ?
                """, eventId, eventId);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_type = 'accounting_event' AND config_id = ?",
                Long.class, eventId);
    }
}
