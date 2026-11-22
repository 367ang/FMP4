package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.api.RollbackRequest;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.posting.service.VoucherPostingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 回滚链路集成测试（P4-09；真实 PostgreSQL，§6.4）。
 *
 * <p>S1 级账务验收用例（任务包 09 DoD）：重复回滚不重复冲减（幂等）、REVERSAL 联动原子性
 * （冲销凭证回滚 → 原单恢复 GENERATED + 清 reversal_date + B 回 NEW，无中间态）、
 * REV_GENERATED 不可直接财务回滚（提示先回滚冲销凭证）、前置不匹配跳过留痕、
 * 历史凭证与处理轨迹保留（不物理删除）、requestId 幂等。
 */
class RollbackIT extends AbstractPostingIT {

    private static final long FORWARD_EVENT_ID = 994001L;
    private static final long REVERSAL_EVENT_ID = 994002L;

    @Autowired
    private RollbackService rollbackService;
    @Autowired
    private com.fmp.accounting.job.service.BatchWorker batchWorker;
    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;
    @Autowired
    private com.fmp.accounting.posting.service.VoucherReversalService reversalService;

    @BeforeEach
    void cleanTargetRecords() {
        // 共享开发库残留隔离：本夹具的目标记录逐测清理（先清子表；posting 属主表由基类清理；
        // target_record_history 同为 target_record 子表——残留历史行触发 FK 违规）
        jdbc.update("DELETE FROM target_record_history");
        jdbc.update("DELETE FROM tgt_pay_order");
        jdbc.update("DELETE FROM tgt_pay_order_cancel");
        jdbc.update("DELETE FROM target_record WHERE target_type IN ('PAY_ORDER', 'PAY_ORDER_CANCEL')");
    }

    // ------------------------------------------------------------- 夹具

    /** 会计事件快照（回滚命令解析用：baseView + reverseBaseOriginal） */
    private long eventRelease(long configId, String baseView, boolean reversal) {
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', ?, COALESCE(MAX(version_no), 0) + 1,
                       CAST(? AS jsonb), CAST(? AS jsonb), 'rb-hash', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'accounting_event' AND config_id = ?
                """, configId,
                "{\"code\":\"EV-RB\",\"reverseBaseOriginal\":" + reversal + "}",
                "{\"eventSource\":{\"id\":1,\"code\":\"ES-RB\",\"sourceMode\":\"TARGET_TABLE\",\"baseView\":\""
                        + baseView + "\"}}",
                configId);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_type='accounting_event' AND config_id=?",
                Long.class, configId);
    }

    /** 目标记录（PAY_ORDER，可指定状态） */
    private long createOrderRecord(String bizNo, String status, LocalDate accountingDate) {
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, ?, ?, (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, bizNo, accountingDate, status, "PAYMENT|PAY_ORDER|" + bizNo + "#" + uuid(), "hash-" + uuid());
        long id = jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, bizNo);
        jdbc.update("INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction) VALUES (?, ?, 100.00, 'PAY')",
                id, accountingDate);
        return id;
    }

    /** 正向凭证 V1（借贷 100）+ 投影 APPLY */
    private long postForwardVoucher(long targetRecordId, long eventId, LocalDate date) {
        long subjectId = subjectId();
        long ruleReleaseId = ruleReleaseId();
        var draft = new com.fmp.accounting.posting.domain.VoucherDraft(
                com.fmp.accounting.posting.domain.SourceType.SYSTEM,
                com.fmp.accounting.posting.domain.VoucherFamily.SYS,
                com.fmp.accounting.posting.domain.EntryKind.NORMAL, date, "成交 " + uuid(),
                null, targetRecordId, eventId, ruleReleaseId, null, null, OPERATOR,
                List.of(line(subjectId, com.fmp.accounting.posting.domain.Direction.DEBIT, "100.00", targetRecordId, ruleReleaseId),
                        line(subjectId, com.fmp.accounting.posting.domain.Direction.CREDIT, "100.00", targetRecordId, ruleReleaseId)));
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
        return voucherId;
    }

    private RollbackRequest rollbackRequest(String type, long eventId, String bizNo, String requestId) {
        return new RollbackRequest(type, eventId, TEST_DATE, TEST_DATE, bizNo, requestId, OPERATOR);
    }

    private void runRollback(RollbackRequest request) {
        rollbackService.create(request);
        batchWorker.tick();
    }

    private Integer attemptStatus(long batchId, String status) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM accounting_attempt WHERE batch_id = ? AND status = ?",
                Integer.class, batchId, status);
    }

    // ------------------------------------------------------------- 错误回滚

    @Test
    void 错误回滚_清错误状态回NEW_历史保留() {
        long eventRel = eventRelease(FORWARD_EVENT_ID, "v_tgt_pay_order", false);
        long aId = createOrderRecord("ORD-ERR-" + uuid(), "GENERATED_ERROR", TEST_DATE);

        RollbackRequest request = rollbackRequest("ERROR", FORWARD_EVENT_ID, null, "rb-err-" + uuid());
        runRollback(request);

        // GENERATED_ERROR → NEW（清 remark/batch_id）
        Map<String, Object> a = jdbc.queryForMap(
                "SELECT accounting_status, remark, batch_id FROM target_record WHERE id = ?", aId);
        assertThat(a.get("accounting_status")).isEqualTo("NEW");
        assertThat(a.get("remark")).isNull();
        assertThat(a.get("batch_id")).isNull();
        // 处理历史保留（append-only）
        assertThat(attemptStatus(jdbc.queryForObject(
                "SELECT batch_id FROM accounting_batch WHERE request_id = ?", Long.class, request.requestId()),
                "SUCCEEDED")).isEqualTo(1);
    }

    @Test
    void 错误回滚_存在有效凭证拒绝_跳过留痕() {
        eventRelease(FORWARD_EVENT_ID, "v_tgt_pay_order", false);
        // 错误记录却带有效凭证（数据不一致）：错误回滚拒绝并跳过留痕（§6.4 前置校验）
        long aId = createOrderRecord("ORD-ERR2-" + uuid(), "GENERATED_ERROR", TEST_DATE);
        postForwardVoucher(aId, FORWARD_EVENT_ID, TEST_DATE);

        runRollback(rollbackRequest("ERROR", FORWARD_EVENT_ID, null, "rb-err2-" + uuid()));

        // 目标状态不变（拒绝回滚），跳过留痕说明原因
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, aId)).isEqualTo("GENERATED_ERROR");
        Integer skipped = jdbc.queryForObject(
                "SELECT count(*) FROM accounting_attempt WHERE status = 'SKIPPED' AND remark LIKE '%有效凭证%'",
                Integer.class);
        assertThat(skipped).isGreaterThanOrEqualTo(1);
    }

    // ------------------------------------------------------------- 财务回滚

    @Test
    void 财务回滚_凭证逻辑失效_投影对称冲减_目标回NEW() {
        eventRelease(FORWARD_EVENT_ID, "v_tgt_pay_order", false);
        long aId = createOrderRecord("ORD-FIN-" + uuid(), "GENERATED", TEST_DATE);
        long v1 = postForwardVoucher(aId, FORWARD_EVENT_ID, TEST_DATE);

        runRollback(rollbackRequest("FINANCIAL", FORWARD_EVENT_ID, null, "rb-fin-" + uuid()));

        // 凭证逻辑失效（不物理删除，血缘保留）
        Map<String, Object> v = jdbc.queryForMap(
                "SELECT effective_status, row_version FROM voucher WHERE id = ?", v1);
        assertThat(v.get("effective_status")).isEqualTo("ROLLED_BACK");
        // 目标回 NEW（清批次字段）
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, aId)).isEqualTo("NEW");
        // 投影对称冲减归零（REVERSE 幂等台账）
        BigDecimal debit = jdbc.queryForObject("""
                SELECT COALESCE(SUM(debit_amount), 0) FROM entry_daily_summary WHERE accounting_date = ?
                """, BigDecimal.class, TEST_DATE);
        assertThat(debit).isEqualByComparingTo("0");
        assertThat(projectionService.verifyIntegrity()).isEmpty();

        // 重复回滚不重复冲减（幂等）：记录已 NEW 被选数自然排除，重跑无新增冲减
        runRollback(rollbackRequest("FINANCIAL", FORWARD_EVENT_ID, null, "rb-fin2-" + uuid()));
        Integer attempts = jdbc.queryForObject(
                "SELECT count(*) FROM accounting_attempt WHERE target_record_id = ?", Integer.class, aId);
        assertThat(attempts).isEqualTo(1);
        Integer ledgerRows = jdbc.queryForObject(
                "SELECT count(*) FROM projection_ledger WHERE voucher_id = ?", Integer.class, v1);
        assertThat(ledgerRows).isEqualTo(2); // APPLY + REVERSE 各一行，无重复
    }

    @Test
    void 财务回滚_REV_GENERATED_拒绝并提示先回滚冲销凭证() {
        eventRelease(FORWARD_EVENT_ID, "v_tgt_pay_order", false);
        long aId = createOrderRecord("ORD-REVGEN-" + uuid(), "REV_GENERATED", TEST_DATE);

        runRollback(rollbackRequest("FINANCIAL", FORWARD_EVENT_ID, null, "rb-revgen-" + uuid()));

        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, aId)).isEqualTo("REV_GENERATED");
        Integer skipped = jdbc.queryForObject(
                "SELECT count(*) FROM accounting_attempt WHERE status = 'SKIPPED' AND remark LIKE '%冲销凭证%'",
                Integer.class);
        assertThat(skipped).isGreaterThanOrEqualTo(1);
    }

    // ------------------------------------------------------------- REVERSAL 联动分支（S1）

    @Test
    void 冲销凭证回滚_联动恢复原单原子性() {
        // 正向：A GENERATED + V1；冲销：B GENERATED + V' + A REV_GENERATED（经统一冲销服务）
        long forwardEventRel = eventRelease(FORWARD_EVENT_ID, "v_tgt_pay_order", false);
        long reversalEventRel = eventRelease(REVERSAL_EVENT_ID, "v_tgt_pay_order_cancel", true);
        long aId = createOrderRecord("ORD-LINK-" + uuid(), "GENERATED", TEST_DATE);
        postForwardVoucher(aId, FORWARD_EVENT_ID, TEST_DATE);
        String aBizNo = jdbc.queryForObject("SELECT biz_no FROM target_record WHERE id = ?", String.class, aId);
        String cancelBizNo = "CLN-" + uuid();
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER_CANCEL', ?, ?, 'NEW', (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, cancelBizNo, TEST_DATE, "CANCEL|PAY_ORDER_CANCEL|" + cancelBizNo, "hash-" + uuid());
        long bId = jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, cancelBizNo);
        jdbc.update("INSERT INTO tgt_pay_order_cancel (target_id, cancel_biz_no, order_no, cancel_date) VALUES (?, ?, ?, ?)",
                bId, cancelBizNo, aBizNo, TEST_DATE);

        // 数据驱动冲销：经统一「复制取反」服务落 V'（A REV_GENERATED + reversal_date 同事务联动，
        // 冲销路径完整编排已在 AccountingBatchIT 覆盖，此处聚焦回滚联动）
        long v1 = jdbc.queryForObject(
                "SELECT id FROM voucher WHERE target_record_id = ? AND entry_kind = 'NORMAL'", Long.class, aId);
        var reversalCommand = new com.fmp.accounting.posting.domain.ReversalCommand(
                v1, TEST_DATE, "batch-worker", null, null, REVERSAL_EVENT_ID, bId);
        long vPrime = reversalService.reverse(reversalCommand).reversalVoucherId();
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, aId)).isEqualTo("REV_GENERATED");
        // B 状态联动由执行批承载（此处直调服务，手工置 GENERATED 模拟批后状态；批次字段任意）
        jdbc.update("UPDATE target_record SET accounting_status = 'GENERATED', batch_id = NULL WHERE id = ?", bId);

        // 财务回滚冲销事件（B GENERATED → V' 逻辑失效 → A 恢复 GENERATED + 清 reversal_date + B 回 NEW）
        runRollback(rollbackRequest("FINANCIAL", REVERSAL_EVENT_ID, null, "rb-link-" + uuid()));
        System.out.println("DBG rbjob=" + jdbc.queryForList("""
                SELECT j.id, j.status, j.error_message FROM batch_job j
                WHERE j.job_type = 'ACCOUNTING_ROLLBACK' ORDER BY j.id DESC LIMIT 1"""));
        System.out.println("DBG rbitems=" + jdbc.queryForList("""
                SELECT i.item_key, i.status, i.result_message FROM batch_item i
                JOIN batch_job j ON j.id = i.batch_id
                WHERE j.job_type = 'ACCOUNTING_ROLLBACK' ORDER BY i.id DESC LIMIT 3"""));

        assertThat(jdbc.queryForObject(
                "SELECT effective_status FROM voucher WHERE id = ?", String.class, vPrime))
                .isEqualTo("ROLLED_BACK");
        Map<String, Object> a = jdbc.queryForMap(
                "SELECT accounting_status, reversal_date FROM target_record WHERE id = ?", aId);
        assertThat(a.get("accounting_status")).isEqualTo("GENERATED");
        assertThat(a.get("reversal_date")).isNull();
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, bId)).isEqualTo("NEW");
        // 同期投影净 0（V1 APPLY + V' APPLY + V' REVERSE，V1 保持有效）
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    // ------------------------------------------------------------- requestId 幂等

    @Test
    void 创建回滚批次_requestId幂等() {
        eventRelease(FORWARD_EVENT_ID, "v_tgt_pay_order", false);
        RollbackRequest request = rollbackRequest("ERROR", FORWARD_EVENT_ID, null, "rb-idem-" + uuid());
        long first = rollbackService.create(request).batchId();
        long replayed = rollbackService.create(request).batchId();
        assertThat(first).isEqualTo(replayed);
    }

}
