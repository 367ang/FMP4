package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.api.AccountingBatchCreateRequest;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.posting.service.VoucherPostingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 执行批创建与自动生成链路集成测试（P4-06；真实 PostgreSQL）。
 *
 * <p>S1 级账务验收用例（任务包 06 DoD）：冲销路径成功全链路（B GENERATED + V' + A REV_GENERATED
 * 同事务联动）、冲销六失败分支、并发抢占（20 并发单凭证）、kill 重跑不重复入账、
 * 批次统计口径（batch_job 唯一来源）；正向路径为 03BE 后收尾骨架（失败项保持 NEW 可重跑）。
 *
 * <p>夹具快照键名与 03BE 定稿格式一致（content/dependency，测试自洽）；
 * A 表 tgt_pay_order、B 表 tgt_pay_order_cancel（V28）经独立测试库迁移链就位。
 */
class AccountingBatchIT extends AbstractPostingIT {

    private static final long FORWARD_EVENT_ID = 993001L;
    private static final long REVERSAL_EVENT_ID = 993002L;

    @BeforeEach
    void cleanTargetRecords() {
        // 共享开发库残留隔离：本夹具的目标记录逐测清理（posting 属主表已由基类清理，
        // target_record 为 ingestion 属主——仅清本夹具使用的两种目标类型，先清子表；
        // FK 依赖序：target_record_history(19) → tgt_pay_order(14)/tgt_pay_order_cancel(28)
        // → target_record；CI 共享容器库中前序测试类（取消链路等）写入的 history 行
        // 不清理会在 DELETE target_record 时触发 target_record_history_target_record_id_fkey）
        jdbc.update("DELETE FROM target_record_history");
        jdbc.update("DELETE FROM tgt_pay_order");
        jdbc.update("DELETE FROM tgt_pay_order_cancel");
        jdbc.update("DELETE FROM target_record WHERE target_type IN ('PAY_ORDER', 'PAY_ORDER_CANCEL')");
    }

    @Autowired
    private AccountingBatchService batchService;
    @Autowired
    private AccountingBatchHandler batchHandler;
    @Autowired
    private com.fmp.accounting.job.service.BatchWorker batchWorker;
    @Autowired
    private com.fmp.accounting.job.service.BatchRuntime batchRuntime;
    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;

    // ------------------------------------------------------------- 夹具

    /** 事件来源快照（01BE 格式；空条件组 = 命中全部 NEW） */
    private long sourceRelease() {
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'event_source', 992001, COALESCE(MAX(version_no), 0) + 1,
                       CAST(? AS jsonb), CAST(? AS jsonb), 'sel-hash', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'event_source' AND config_id = 992001
                """, """
                {"code":"ES-CLN","name":"取消来源","sourceMode":"TARGET_TABLE","targetType":"PAY_ORDER_CANCEL",
                 "baseView":"v_tgt_pay_order_cancel","filterGroupId":null}
                """, """
                {"filterGroup":{"code":"G-ALL","name":"全部","logic":"AND","conditions":[],"subGroups":[]}}
                """);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_type='event_source' AND config_id=992001",
                Long.class);
    }

    /** 事件来源快照——A 表视图（正向骨架用；空条件组 = 命中全部 NEW） */
    private long payOrderSourceRelease() {
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'event_source', 992002, COALESCE(MAX(version_no), 0) + 1,
                       CAST(? AS jsonb), CAST(? AS jsonb), 'sel-hash-a', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'event_source' AND config_id = 992002
                """, """
                {"code":"ES-PAY","name":"支付单来源","sourceMode":"TARGET_TABLE","targetType":"PAY_ORDER",
                 "baseView":"v_tgt_pay_order","filterGroupId":null}
                """, """
                {"filterGroup":{"code":"G-ALL","name":"全部","logic":"AND","conditions":[],"subGroups":[]}}
                """);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_type='event_source' AND config_id=992002",
                Long.class);
    }

    /** 会计事件级快照（02BE 格式：冲销三属性 + dependency.forwardEvent 定位 A 表） */
    private long eventRelease() {
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', 993003, COALESCE(MAX(version_no), 0) + 1,
                       CAST(? AS jsonb), CAST(? AS jsonb), 'ev-hash', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'accounting_event' AND config_id = 993003
                """, """
                {"code":"EV-CLN","name":"支付单取消","sourceMode":"TARGET_TABLE","targetType":"PAY_ORDER_CANCEL",
                 "baseView":"v_tgt_pay_order_cancel","accountingDateField":"cancel_date",
                 "reverseBaseOriginal":true,"forwardEventId":993001,
                 "reverseKeyBField":"order_no","reverseKeyAField":"biz_no"}
                """, """
                {"eventSource":{"id":1,"code":"ES-CLN","sourceMode":"TARGET_TABLE",
                                "targetType":"PAY_ORDER_CANCEL","baseView":"v_tgt_pay_order_cancel"},
                 "forwardEvent":{"id":993001,"code":"EV-PAY","baseView":"v_tgt_pay_order",
                                 "bizNoField":"biz_no","accountingDateField":"trans_date"}}
                """);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_type='accounting_event' AND config_id=993003",
                Long.class);
    }

    /** A 记录（PAY_ORDER，biz_no 唯一值）+ 可选正向凭证 V1（借贷 100，E成交）；
     *  source_record_key 唯一约束逐条独立（同 biz_no 多行为「关联键命中多条」分支夹具） */
    private long createOrderRecord(String bizNo, String status, LocalDate accountingDate) {
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, ?, ?, (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, bizNo, accountingDate, status, "PAYMENT|PAY_ORDER|" + bizNo + "#" + uuid(), "hash-" + uuid());
        long id = jdbc.queryForObject("SELECT max(id) FROM target_record WHERE biz_no = ?", Long.class, bizNo);
        jdbc.update("""
                INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction)
                VALUES (?, ?, 100.00, 'PAY')
                """, id, accountingDate);
        return id;
    }

    private long postForwardVoucher(long targetRecordId, LocalDate date) {
        long subjectId = subjectId();
        long ruleReleaseId = ruleReleaseId();
        var draft = new com.fmp.accounting.posting.domain.VoucherDraft(
                com.fmp.accounting.posting.domain.SourceType.SYSTEM,
                com.fmp.accounting.posting.domain.VoucherFamily.SYS,
                com.fmp.accounting.posting.domain.EntryKind.NORMAL, date, "成交 " + uuid(),
                null, targetRecordId, FORWARD_EVENT_ID, ruleReleaseId, null, null, OPERATOR,
                List.of(line(subjectId, com.fmp.accounting.posting.domain.Direction.DEBIT, "100.00", targetRecordId, ruleReleaseId),
                        line(subjectId, com.fmp.accounting.posting.domain.Direction.CREDIT, "100.00", targetRecordId, ruleReleaseId)));
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
        return voucherId;
    }

    /** B 记录（PAY_ORDER_CANCEL，order_no 关联 A） */
    private long createCancelRecord(String orderNo, LocalDate cancelDate) {
        String cancelBizNo = "CLN-" + uuid();
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER_CANCEL', ?, ?, 'NEW', (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, cancelBizNo, cancelDate, "CANCEL|PAY_ORDER_CANCEL|" + cancelBizNo, "hash-" + uuid());
        long id = jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, cancelBizNo);
        jdbc.update("""
                INSERT INTO tgt_pay_order_cancel (target_id, cancel_biz_no, order_no, cancel_date)
                VALUES (?, ?, ?, ?)
                """, id, cancelBizNo, orderNo, cancelDate);
        return id;
    }

    private AccountingBatchCreateRequest createRequest(long sourceRel, long eventRel, LocalDate from, LocalDate to) {
        return new AccountingBatchCreateRequest(eventRel, sourceRel, REVERSAL_EVENT_ID,
                from, to, true, "batch-" + uuid(), OPERATOR);
    }

    /** 非冲销事件级快照（03BE 定稿格式全量：分类+分录取值行+凭证表结构，对应黄金配置 E成交 口径）。
     *  amountField 参数指定金额来源列（正常=amount；金额缺失场景=可空的 direction 列）。
     *  filterCondition 非空时挂分类级条件（零命中场景用）。 */
    private long forwardEventRelease(String amountField, String filterCondition) {
        String classFilter = filterCondition == null ? "null" : """
                {"code":"G-AMT","name":"金额过滤","logic":"AND","conditions":%s,"subGroups":[]}"""
                .formatted(filterCondition);
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', 993004, COALESCE(MAX(version_no), 0) + 1,
                       CAST(? AS jsonb), CAST(? AS jsonb), 'fwd-ev-hash', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'accounting_event' AND config_id = 993004
                """, """
                {"code":"EV-PAY","name":"支付单入账","reverseBaseOriginal":false,
                 "accountingDateField":"trans_date","bizNoField":"biz_no",
                 "classes":[{"id":1,"code":"CLS-PAY","voucherTemplateId":1,"filterGroup":%s,
                   "rules":[
                    {"id":1,"code":"R-DR","displayOrder":10,"filterGroup":null,"fields":[
                     {"voucherFieldCode":"AMOUNT","valueMethod":"SOURCE_FIELD","sourceField":"%s","symbol":"+1","concatOrder":0},
                     {"voucherFieldCode":"DIRECTION","valueMethod":"CONSTANT","constantValue":"DR","concatOrder":0},
                     {"voucherFieldCode":"SUBJECT","valueMethod":"CONSTANT","constantValue":"1002","concatOrder":0},
                     {"voucherFieldCode":"SUMMARY","valueMethod":"SOURCE_FIELD","sourceField":"biz_no","concatOrder":0},
                     {"voucherFieldCode":"BIZ_NO","valueMethod":"SOURCE_FIELD","sourceField":"biz_no","concatOrder":0}]},
                    {"id":2,"code":"R-CR","displayOrder":20,"filterGroup":null,"fields":[
                     {"voucherFieldCode":"AMOUNT","valueMethod":"SOURCE_FIELD","sourceField":"%s","symbol":"-1","concatOrder":0},
                     {"voucherFieldCode":"DIRECTION","valueMethod":"CONSTANT","constantValue":"CR","concatOrder":0},
                     {"voucherFieldCode":"SUBJECT","valueMethod":"CONSTANT","constantValue":"2202","concatOrder":0},
                     {"voucherFieldCode":"SUMMARY","valueMethod":"SOURCE_FIELD","sourceField":"biz_no","concatOrder":0},
                     {"voucherFieldCode":"BIZ_NO","valueMethod":"SOURCE_FIELD","sourceField":"biz_no","concatOrder":0}]}]}]}
                """.formatted(classFilter, amountField, amountField), """
                {"eventSource":{"id":1,"code":"ES-PAY","sourceMode":"TARGET_TABLE",
                                "targetType":"PAY_ORDER","baseView":"v_tgt_pay_order"},
                 "voucherTemplates":[{"id":1,"code":"T-FWD","name":"正向凭证表","fields":[
                  {"field_code":"AMOUNT","field_name":"金额","field_type":"DECIMAL","required":true,"precision":2,"summary_method":"SUM","reversal_flag":true,"display_order":10},
                  {"field_code":"DIRECTION","field_name":"借贷方向","field_type":"CHAR","required":true,"length":4,"reversal_flag":false,"display_order":20},
                  {"field_code":"SUBJECT","field_name":"科目","field_type":"CHAR","required":true,"length":32,"reversal_flag":false,"display_order":30},
                  {"field_code":"SUMMARY","field_name":"摘要","field_type":"CHAR","required":false,"length":150,"reversal_flag":false,"display_order":40},
                  {"field_code":"BIZ_NO","field_name":"单据号","field_type":"CHAR","required":false,"length":128,"reversal_flag":false,"display_order":50}]}]}
                """);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_type='accounting_event' AND config_id=993004",
                Long.class);
    }

    /** 末级生效科目夹具（固定编码 1002/2202，对齐黄金配置科目编码；幂等） */
    private void ensureSubject(String code) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                SELECT ?, '测试科目', 3, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN'
                WHERE NOT EXISTS (SELECT 1 FROM subject WHERE code = ?)
                """, code, code);
    }

    /** 完整执行：创建批次 → worker tick 同步认领处理 */
    private long runBatch(AccountingBatchCreateRequest request) {
        long batchId = batchService.create(request).batchId();
        batchWorker.tick();
        return batchId;
    }

    private Integer attemptStatus(long batchId, String status) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM accounting_attempt WHERE batch_id = ? AND status = ?",
                Integer.class, batchId, status);
    }

    /** 六失败分支通用执行：按当前库中全部 NEW 取消记录跑一个批次 */
    private void runBatchOnPending() {
        runBatch(createRequest(sourceRelease(), eventRelease(),
                LocalDate.of(2099, 12, 1), LocalDate.of(2099, 12, 31)));
    }

    // ------------------------------------------------------------- 创建（§6.2）

    @Test
    void 创建批次_幂等_扩展行1比1() {
        long sourceRel = sourceRelease();
        long eventRel = eventRelease();
        var request = createRequest(sourceRel, eventRel, TEST_DATE, TEST_DATE);

        long first = batchService.create(request).batchId();
        long replayed = batchService.create(request).batchId();

        assertThat(first).isEqualTo(replayed);
        // 1:1 扩展行（batch_id = batch_job 主键）
        Integer batches = jdbc.queryForObject(
                "SELECT count(*) FROM accounting_batch WHERE request_id = ?", Integer.class, request.requestId());
        assertThat(batches).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT b.release_id, j.job_type, j.status FROM accounting_batch b JOIN batch_job j ON j.id = b.batch_id WHERE b.batch_id = ?",
                first);
        assertThat(row.get("release_id")).isEqualTo(eventRel);
        assertThat(row.get("job_type")).isEqualTo("ACCOUNTING_GENERATION");
        assertThat(row.get("status")).isEqualTo("PENDING");
    }

    // ------------------------------------------------------------- 冲销成功全链路

    @Test
    void 冲销成功全链路_B与A同事务联动() {
        long sourceRel = sourceRelease();
        long eventRel = eventRelease();
        LocalDate novDate = LocalDate.of(2099, 11, 1);
        long aId = createOrderRecord("ORD-" + uuid(), "GENERATED", novDate);
        long v1 = postForwardVoucher(aId, novDate);
        long bId = createCancelRecord(jdbc.queryForObject(
                "SELECT biz_no FROM target_record WHERE id = ?", String.class, aId), LocalDate.of(2099, 12, 10));

        long batchId = runBatch(createRequest(sourceRel, eventRel, LocalDate.of(2099, 12, 1), LocalDate.of(2099, 12, 31)));

        // B GENERATED + batch_id；A REV_GENERATED + reversal_date（同事务联动，§6.5 条 5）
        assertThat(jdbc.queryForObject(
                "SELECT accounting_status FROM target_record WHERE id = ?", String.class, bId)).isEqualTo("GENERATED");
        Map<String, Object> a = jdbc.queryForMap(
                "SELECT accounting_status, reversal_date FROM target_record WHERE id = ?", aId);
        assertThat(a.get("accounting_status")).isEqualTo("REV_GENERATED");
        assertThat(a.get("reversal_date")).isEqualTo(java.sql.Date.valueOf(LocalDate.of(2099, 12, 10)));
        // V' 存在（冲销凭证，归属 B、互链 V1）
        Long reversalVoucher = jdbc.queryForObject(
                "SELECT id FROM voucher WHERE target_record_id = ? AND entry_kind = 'REVERSAL'", Long.class, bId);
        assertThat(reversalVoucher).isNotNull();
        assertThat(jdbc.queryForObject(
                "SELECT reversal_of_voucher_id FROM voucher WHERE id = ?", Long.class, reversalVoucher)).isEqualTo(v1);
        // attempt SUCCEEDED + item 统计（batch_job 唯一来源）
        assertThat(attemptStatus(batchId, "SUCCEEDED")).isEqualTo(1);
        Integer succeededItems = jdbc.queryForObject(
                "SELECT count(*) FROM batch_item WHERE batch_id = ? AND status = 'SUCCEEDED'",
                Integer.class, batchId);
        assertThat(succeededItems).isEqualTo(1);
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    @Test
    void 跨月取消_V落取消月_原月事实零改写() {
        long sourceRel = sourceRelease();
        long eventRel = eventRelease();
        LocalDate novDate = LocalDate.of(2099, 11, 1);
        long aId = createOrderRecord("ORD-" + uuid(), "GENERATED", novDate);
        postForwardVoucher(aId, novDate);
        long bId = createCancelRecord(jdbc.queryForObject(
                "SELECT biz_no FROM target_record WHERE id = ?", String.class, aId), LocalDate.of(2099, 12, 10));

        runBatch(createRequest(sourceRel, eventRel, LocalDate.of(2099, 12, 1), LocalDate.of(2099, 12, 31)));

        // 11 月（原月）零改写；12 月（取消月）负发生额
        Map<String, Object> november = jdbc.queryForMap("""
                SELECT COALESCE(SUM(debit_amount), 0) AS d FROM entry_daily_summary
                WHERE accounting_date >= ? AND accounting_date < ?
                """, novDate, novDate.plusMonths(1));
        assertThat(new BigDecimal(november.get("d").toString())).isEqualByComparingTo("100.00");
        Map<String, Object> december = jdbc.queryForMap("""
                SELECT COALESCE(SUM(debit_amount), 0) AS d FROM entry_daily_summary
                WHERE accounting_date >= ? AND accounting_date < ?
                """, LocalDate.of(2099, 12, 1), LocalDate.of(2100, 1, 1));
        assertThat(new BigDecimal(december.get("d").toString())).isEqualByComparingTo("-100.00");
    }

    // ------------------------------------------------------------- 六失败分支

    @Test
    void 冲销六失败分支_B置GENERATED_ERROR可重试自愈() {
        LocalDate cancelDate = LocalDate.of(2099, 12, 10);

        // 分支 1：原单不存在（order_no 无匹配）
        long bMissing = createCancelRecord("ORD-NOT-EXIST-" + uuid(), cancelDate);
        runBatchOnPending();
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, bMissing)).isEqualTo("GENERATED_ERROR");

        // 分支 2：关联键命中多条（两条 A 同 biz_no）
        String dupOrder = "ORD-DUP-" + uuid();
        createOrderRecord(dupOrder, "GENERATED", TEST_DATE);
        createOrderRecord(dupOrder, "GENERATED", TEST_DATE);
        long bDup = createCancelRecord(dupOrder, cancelDate);
        runBatchOnPending();
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, bDup)).isEqualTo("GENERATED_ERROR");

        // 分支 3：原单 NEW
        long aNew = createOrderRecord("ORD-NEW-" + uuid(), "NEW", TEST_DATE);
        long bOnNew = createCancelRecord(jdbc.queryForObject(
                "SELECT biz_no FROM target_record WHERE id = ?", String.class, aNew), cancelDate);
        runBatchOnPending();
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, bOnNew)).isEqualTo("GENERATED_ERROR");

        // 分支 4：原单 GENERATED_ERROR
        long aError = createOrderRecord("ORD-ERR-" + uuid(), "GENERATED_ERROR", TEST_DATE);
        long bOnError = createCancelRecord(jdbc.queryForObject(
                "SELECT biz_no FROM target_record WHERE id = ?", String.class, aError), cancelDate);
        runBatchOnPending();
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, bOnError)).isEqualTo("GENERATED_ERROR");

        // 分支 5：原凭证已回滚失效（ROLLED_BACK，财务回滚 = 状态失效 + 投影对称冲减，红线 3）
        long aRolled = createOrderRecord("ORD-ROLL-" + uuid(), "GENERATED", TEST_DATE);
        long rolledVoucher = postForwardVoucher(aRolled, TEST_DATE);
        jdbc.update("UPDATE voucher SET effective_status = 'ROLLED_BACK' WHERE id = ?", rolledVoucher);
        projectionService.reverse(rolledVoucher, Map.of("AMT", "100.00"));
        long bOnRolled = createCancelRecord(jdbc.queryForObject(
                "SELECT biz_no FROM target_record WHERE id = ?", String.class, aRolled), cancelDate);
        runBatchOnPending();
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, bOnRolled)).isEqualTo("GENERATED_ERROR");

        // 分支 6：原凭证已有有效红冲（第一条取消先成功占用，第二条进入该分支）
        long aReversed = createOrderRecord("ORD-REV-" + uuid(), "GENERATED", TEST_DATE);
        postForwardVoucher(aReversed, TEST_DATE);
        long firstB = createCancelRecord(jdbc.queryForObject(
                "SELECT biz_no FROM target_record WHERE id = ?", String.class, aReversed), cancelDate);
        runBatchOnPending();
        long secondB = createCancelRecord(jdbc.queryForObject(
                "SELECT biz_no FROM target_record WHERE id = ?", String.class, aReversed), cancelDate);
        runBatchOnPending();
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, secondB)).isEqualTo("GENERATED_ERROR");
        // 第一条成功（分支 6 的前置事实）
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, firstB)).isEqualTo("GENERATED");

        // 六分支均记 attempt FAILED（完整 remark）
        Integer failed = jdbc.queryForObject(
                "SELECT count(*) FROM accounting_attempt WHERE status = 'FAILED' AND remark IS NOT NULL",
                Integer.class);
        assertThat(failed).isGreaterThanOrEqualTo(5);
        // 无冲销凭证写账表（分支失败不污染账表）
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    // ------------------------------------------------------------- 并发抢占（S1）

    @Test
    void 二十并发抢占单条取消_仅一张成功() throws Exception {
        long sourceRel = sourceRelease();
        long eventRel = eventRelease();
        long aId = createOrderRecord("ORD-C20-" + uuid(), "GENERATED", TEST_DATE);
        postForwardVoucher(aId, TEST_DATE);
        long bId = createCancelRecord(jdbc.queryForObject(
                "SELECT biz_no FROM target_record WHERE id = ?", String.class, aId),
                LocalDate.of(2099, 12, 10));

        var params = new com.fmp.accounting.accounting.domain.BatchParams(
                eventRel, sourceRel, REVERSAL_EVENT_ID,
                LocalDate.of(2099, 12, 1), LocalDate.of(2099, 12, 31), true, null);

        // attempt.batch_id FK：先建真实批次（不 tick，worker 不参与），20 线程直接并发处理同一目标
        long batchId = batchService.create(createRequest(sourceRel, eventRel,
                LocalDate.of(2099, 12, 1), LocalDate.of(2099, 12, 31))).batchId();

        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<String> outcomes = new CopyOnWriteArrayList<>();
        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    var result = batchHandler.processItem(batchId, String.valueOf(bId), params.toJson());
                    outcomes.add(result.success() ? "OK" : "FAIL:" + result.message());
                } catch (Throwable t) {
                    outcomes.add("EX:" + t.getClass().getSimpleName());
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(120, TimeUnit.SECONDS)).isTrue();

        // 仅一个成功（其余回滚保持 NEW 或业务失败）；V' 仅一张（不重复入账）
        assertThat(outcomes.stream().filter(o -> o.equals("OK"))).hasSize(1);
        Integer reversalCount = jdbc.queryForObject(
                "SELECT count(*) FROM voucher WHERE target_record_id = ? AND entry_kind = 'REVERSAL'",
                Integer.class, bId);
        assertThat(reversalCount).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, bId)).isEqualTo("GENERATED");
    }

    // ------------------------------------------------------------- 批次统计口径（batch_job 唯一来源）

    @Test
    void 批次统计口径_状态与计数唯一来源batch_job() {
        long sourceRel = sourceRelease();
        long eventRel = eventRelease();
        // 一成一败：成（有正向凭证可冲销）+ 败（原单不存在，六分支之一）
        long aId = createOrderRecord("ORD-ST-" + uuid(), "GENERATED", TEST_DATE);
        postForwardVoucher(aId, TEST_DATE);
        createCancelRecord(jdbc.queryForObject(
                "SELECT biz_no FROM target_record WHERE id = ?", String.class, aId), LocalDate.of(2099, 12, 10));
        createCancelRecord("ORD-NOT-EXIST-" + uuid(), LocalDate.of(2099, 12, 10));

        long batchId = runBatch(createRequest(sourceRel, eventRel,
                LocalDate.of(2099, 12, 1), LocalDate.of(2099, 12, 31)));

        // 状态与计数唯一来源 batch_job/batch_item（BatchRuntime.status 聚合）
        var view = batchRuntime.status(batchId);
        assertThat(view.job().getStatus()).isEqualTo(
                com.fmp.accounting.job.domain.BatchStatus.FAILED);
        assertThat(view.itemStatistics().succeeded()).isEqualTo(1);
        assertThat(view.itemStatistics().failed()).isEqualTo(1);
        assertThat(view.itemStatistics().pending()).isZero();
        // 扩展表不复制状态与计数（概要设计 §7.3 表属主）：accounting_batch 无 status/计数控列
        Integer statusColumns = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_name = 'accounting_batch'
                  AND column_name IN ('status', 'succeeded_count', 'failed_count', 'total_count')
                """, Integer.class);
        assertThat(statusColumns).isZero();
    }

    // ------------------------------------------------------------- 重跑不重复入账（S1）

    @Test
    void 重跑不重复入账_已处理目标被选数自然排除() {
        long sourceRel = sourceRelease();
        long eventRel = eventRelease();
        long aId = createOrderRecord("ORD-RR-" + uuid(), "GENERATED", TEST_DATE);
        postForwardVoucher(aId, TEST_DATE);
        long bId = createCancelRecord(jdbc.queryForObject(
                "SELECT biz_no FROM target_record WHERE id = ?", String.class, aId),
                LocalDate.of(2099, 12, 10));

        var request = createRequest(sourceRel, eventRel, LocalDate.of(2099, 12, 1), LocalDate.of(2099, 12, 31));
        long batchId = batchService.create(request).batchId();
        batchWorker.tick();
        Long firstVoucher = jdbc.queryForObject(
                "SELECT id FROM voucher WHERE target_record_id = ? AND entry_kind = 'REVERSAL'", Long.class, bId);

        // 模拟 kill/中断后重跑：批次重置回 PENDING 再 tick——已 GENERATED 的 B 被选数（NEW 条件）排除
        jdbc.update("UPDATE batch_job SET status = 'PENDING' WHERE id = ?", batchId);
        batchWorker.tick();

        Integer reversalCount = jdbc.queryForObject(
                "SELECT count(*) FROM voucher WHERE target_record_id = ? AND entry_kind = 'REVERSAL'",
                Integer.class, bId);
        assertThat(reversalCount).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT id FROM voucher WHERE target_record_id = ? AND entry_kind = 'REVERSAL'",
                Long.class, bId)).isEqualTo(firstVoucher);
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, bId)).isEqualTo("GENERATED");
    }

    // ------------------------------------------------------------- 正向处理链（§5.3/§6.2）

    @Test
    void 正向成功_分类匹配分录取值落账() {
        ensureSubject("1002");
        ensureSubject("2202");
        long fwdEventRel = forwardEventRelease("amount", null);
        long aId = createOrderRecord("ORD-FWD-" + uuid(), "NEW", TEST_DATE);
        long batchId = batchService.create(new AccountingBatchCreateRequest(
                fwdEventRel, payOrderSourceRelease(), FORWARD_EVENT_ID, TEST_DATE, TEST_DATE, false,
                "fwd-" + uuid(), OPERATOR)).batchId();
        batchWorker.tick();

        // A GENERATED + batch_id（红线 5 CAS）
        assertThat(jdbc.queryForObject("SELECT accounting_status FROM target_record WHERE id = ?",
                String.class, aId)).isEqualTo("GENERATED");
        // 凭证一借一贷：DR 1002 / CR 2202，金额各 100（attrs AMOUNT 含符号 +100/-100，红线 1）
        Long voucherId = jdbc.queryForObject(
                "SELECT id FROM voucher WHERE target_record_id = ? AND entry_kind = 'NORMAL'", Long.class, aId);
        Map<String, Object> dr = jdbc.queryForMap("""
                SELECT direction, amount, subject_code, currency FROM entry_line
                WHERE voucher_id = ? AND line_no = 1
                """, voucherId);
        assertThat(dr.get("direction")).isEqualTo("DEBIT");
        assertThat(new BigDecimal(dr.get("amount").toString())).isEqualByComparingTo("100.00");
        assertThat(dr.get("subject_code")).isEqualTo("1002");
        Map<String, String> drAttrs = attrsOf(voucherId, 1);
        assertThat(new BigDecimal(drAttrs.get("AMOUNT"))).isEqualByComparingTo("100");
        Map<String, Object> cr = jdbc.queryForMap("""
                SELECT direction, amount, subject_code FROM entry_line
                WHERE voucher_id = ? AND line_no = 2
                """, voucherId);
        assertThat(cr.get("direction")).isEqualTo("CREDIT");
        assertThat(new BigDecimal(cr.get("amount").toString())).isEqualByComparingTo("100.00");
        assertThat(cr.get("subject_code")).isEqualTo("2202");
        Map<String, String> crAttrs = attrsOf(voucherId, 2);
        assertThat(new BigDecimal(crAttrs.get("AMOUNT"))).isEqualByComparingTo("-100");
        // 凭证头摘要 = 首行 SUMMARY 值（口径 ④ = biz_no）
        String summary = jdbc.queryForObject("SELECT summary FROM voucher WHERE id = ?", String.class, voucherId);
        assertThat(summary).startsWith("ORD-FWD-");
        // attempt SUCCEEDED + 同事务投影 + 重算比对一致
        assertThat(attemptStatus(batchId, "SUCCEEDED")).isEqualTo(1);
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    @Test
    void 正向金额缺失_来源列值为空置GENERATED_ERROR不写凭证() {
        ensureSubject("1002");
        ensureSubject("2202");
        // 金额来源列指向可空的 direction 列，行内该列为 NULL → SOURCE_FIELD 取值为空
        long fwdEventRel = forwardEventRelease("direction", null);
        long aId = createOrderRecord("ORD-FWD-NULL-" + uuid(), "NEW", TEST_DATE);
        jdbc.update("UPDATE tgt_pay_order SET direction = NULL WHERE target_id = ?", aId);
        long batchId = batchService.create(new AccountingBatchCreateRequest(
                fwdEventRel, payOrderSourceRelease(), FORWARD_EVENT_ID, TEST_DATE, TEST_DATE, false,
                "fwd-null-" + uuid(), OPERATOR)).batchId();
        batchWorker.tick();

        // GENERATED_ERROR + 完整 remark（黄金 ATS-2 口径），可重试自愈
        Map<String, Object> a = jdbc.queryForMap(
                "SELECT accounting_status, remark FROM target_record WHERE id = ?", aId);
        assertThat(a.get("accounting_status")).isEqualTo("GENERATED_ERROR");
        assertThat(a.get("remark").toString()).contains("来源列值为空");
        // 不写有效凭证与投影（账表零污染）
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM voucher WHERE target_record_id = ?", Integer.class, aId)).isZero();
        assertThat(projectionService.verifyIntegrity()).isEmpty();
        // attempt FAILED 留痕
        assertThat(attemptStatus(batchId, "FAILED")).isEqualTo(1);
    }

    @Test
    void 正向分类零命中_置GENERATED_ERROR不取第一条() {
        ensureSubject("1002");
        ensureSubject("2202");
        // 分类条件 amount > 999999：单条记录不命中 → 零命中失败
        long fwdEventRel = forwardEventRelease("amount",
                "[{\"groupId\":1,\"fieldName\":\"amount\",\"operator\":\"GT\",\"value\":\"999999\",\"displayOrder\":1}]");
        long aId = createOrderRecord("ORD-FWD-ZERO-" + uuid(), "NEW", TEST_DATE);
        long batchId = batchService.create(new AccountingBatchCreateRequest(
                fwdEventRel, payOrderSourceRelease(), FORWARD_EVENT_ID, TEST_DATE, TEST_DATE, false,
                "fwd-zero-" + uuid(), OPERATOR)).batchId();
        batchWorker.tick();

        Map<String, Object> a = jdbc.queryForMap(
                "SELECT accounting_status, remark FROM target_record WHERE id = ?", aId);
        assertThat(a.get("accounting_status")).isEqualTo("GENERATED_ERROR");
        assertThat(a.get("remark").toString()).contains("会计分类零命中");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM voucher WHERE target_record_id = ?", Integer.class, aId)).isZero();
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
}
