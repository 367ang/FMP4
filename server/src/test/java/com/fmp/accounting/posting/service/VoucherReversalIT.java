package com.fmp.accounting.posting.service;

import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryKind;
import com.fmp.accounting.posting.domain.ReversalCommand;
import com.fmp.accounting.posting.domain.ReversalResult;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherTemplateSnapshot;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 统一冲销凭证集成测试（P4-10；真实 PostgreSQL）。
 *
 * <p>S1 级账务验收用例（任务包 10 DoD）：人工与数据驱动并发冲同一原凭证仅一张成功（先到先得）、
 * 跨月红冲原月事实零改写 + 红冲月负发生额、同期净 0（ATS-3 特例）、重复红冲拒绝、
 * 快照版本隔离（改版后红冲历史凭证仍按原结构取反）；另覆盖手工凭证红冲与审计留痕。
 */
class VoucherReversalIT extends AbstractPostingIT {

    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;
    @Autowired
    private VoucherReversalService reversalService;

    // ------------------------------------------------------------- 夹具


    /** 带凭证表快照依赖的 rule_release（dependency_json.voucherTemplates，03BE 定稿打包格式） */
    private long releaseWithContent(String dependencyJson) {
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', 991001, COALESCE(MAX(version_no), 0) + 1,
                       '{}'::jsonb, CAST(? AS jsonb), 'rev-hash', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'accounting_event' AND config_id = 991001
                """, dependencyJson);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_id = 991001", Long.class);
    }

    /** 快照依赖：AMT（金额）reversal_flag + SUM 维度；日期字段不取反（fields 按 display_order 升序） */
    private static String snapshotJson(boolean amtReversalFlag) {
        return """
                {"voucherTemplates":[{"id":1,"code":"T-FIXTURE","name":"夹具凭证表","fields":[{"field_code":"AMT","field_name":"金额","field_type":"DECIMAL","reversal_flag":%s,"summary_method":"SUM","display_order":1},{"field_code":"BIZDAY","field_name":"业务日期","field_type":"DATE","reversal_flag":false,"display_order":2}]}]}
                """.formatted(amtReversalFlag).trim();
    }

    /** 带快照与 attrs 的系统凭证（amount/100，AMT 动态字段），分录关联目标记录与快照 */
    private long postVoucherWithSnapshot(LocalDate date, long releaseId, String attrs) {
        long subjectId = subjectId();
        long tr = targetRecordId();
        var draft = new VoucherDraft(
                com.fmp.accounting.posting.domain.SourceType.SYSTEM, com.fmp.accounting.posting.domain.VoucherFamily.SYS,
                com.fmp.accounting.posting.domain.EntryKind.NORMAL, date, "成交凭证快照 " + uuid(),
                null, tr, null, releaseId, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "100.00", tr, releaseId, Map.of("AMT", "100.00", "BIZDAY", date.toString())),
                        line(subjectId, Direction.CREDIT, "100.00", tr, releaseId, Map.of("AMT", "100.00"))));
        // AMT 为 SUM 维度字段：两张凭证维度一致（AMT=100.00），投影维度由 apply 显式传入
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
        return voucherId;
    }

    private ReversalCommand manualCommand(long voucherId, LocalDate reversalDate) {
        return new ReversalCommand(voucherId, reversalDate, OPERATOR, "rev-" + uuid(), null, null, null);
    }

    /** 数据驱动命令（冲销事件路径，任务包 06 调用形态：会计日期 = B 入账日期、归属 B、携带批次） */
    private ReversalCommand dataDrivenCommand(long voucherId, LocalDate cancelDate, long batchId) {
        return new ReversalCommand(voucherId, cancelDate, "batch-worker", null, batchId, 991002L, targetRecordId());
    }



    private void markTargetGenerated(long voucherId) {
        Long tr = jdbc.queryForObject("SELECT target_record_id FROM voucher WHERE id = ?", Long.class, voucherId);
        jdbc.update("UPDATE target_record SET accounting_status = 'GENERATED' WHERE id = ?", tr);
    }

    /** 按月聚合投影行（entry_daily_summary 维度为日期粒度，月份取 [1日, 次月1日) 范围） */
    private Map<String, Object> summaryOfMonth(String yyyyMM) {
        java.time.YearMonth month = java.time.YearMonth.parse(yyyyMM,
                java.time.format.DateTimeFormatter.ofPattern("yyyyMM"));
        LocalDate begin = month.atDay(1);
        LocalDate end = month.plusMonths(1).atDay(1);
        return jdbc.queryForMap("""
                SELECT COALESCE(SUM(debit_amount), 0) AS debit_amount,
                       COALESCE(SUM(credit_amount), 0) AS credit_amount
                FROM entry_daily_summary
                WHERE accounting_date >= ? AND accounting_date < ?
                """, begin, end);
    }

    /** 数据驱动执行批：先造 batch_job 行（voucher.batch_id FK 引用） */


    private String attrsOf(long voucherId) {
        return jdbc.queryForObject(
                "SELECT attrs::text FROM entry_line WHERE voucher_id = ? AND line_no = 1", String.class, voucherId);
    }

    /** attrs JSONB 断言辅助：解析为 Map（jsonb 文本键值带空格，直接字符串包含不可靠） */
    private Map<String, String> attrsMapOf(long voucherId) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(attrsOf(voucherId), new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() { });
        } catch (Exception e) {
            throw new IllegalStateException("attrs JSON 解析失败", e);
        }
    }

    // ------------------------------------------------------------- 全链路（§6.5 条 1~5）

    @Test
    void 人工红冲全链路_负数同向_互链_投影_目标联动_审计() {
        long releaseId = releaseWithContent(snapshotJson(true));
        long original = postVoucherWithSnapshot(TEST_DATE, releaseId, null);
        markTargetGenerated(original);
        Long originalTarget = jdbc.queryForObject(
                "SELECT target_record_id FROM voucher WHERE id = ?", Long.class, original);

        ReversalResult result = reversalService.reverse(manualCommand(original, TEST_DATE));

        // 冲销凭证：REVERSAL、沿用 SYS 族、独立凭证号、立即生效
        var head = postingService.queryVoucher(result.reversalVoucherId()).orElseThrow();
        assertThat(head.entryKind()).isEqualTo(EntryKind.REVERSAL);
        assertThat(head.reversalOfVoucherId()).isEqualTo(original);
        assertThat(head.voucherNo()).startsWith("SYS-" + TEST_MONTH + "-");
        assertThat(head.reviewStatus().name()).isEqualTo("NOT_REQUIRED");
        assertThat(head.effectiveStatus().name()).isEqualTo("EFFECTIVE");
        assertThat(head.summary()).contains(jdbc.queryForObject(
                "SELECT voucher_no FROM voucher WHERE id = ?", String.class, original));
        // 复制取反：方向保留、金额为负；AMT 反冲字段取相反数、BIZDAY 复制
        var lines = postingService.queryLines(result.reversalVoucherId());
        assertThat(lines).hasSize(2)
                .allSatisfy(l -> assertThat(l.amount()).isLessThan(BigDecimal.ZERO));
        assertThat(lines.get(0).direction()).isEqualTo(Direction.DEBIT);
        Map<String, String> reversedAttrs = attrsMapOf(result.reversalVoucherId());
        assertThat(reversedAttrs).containsEntry("AMT", "-100.00").containsEntry("BIZDAY", TEST_DATE.toString());
        // 负向投影：同维度对冲（同期净 0，ATS-3 特例）
        Map<String, Object> summary = summaryOfMonth(TEST_MONTH);
        assertThat(new BigDecimal(summary.get("debit_amount").toString())).isEqualByComparingTo("0.00");
        assertThat(new BigDecimal(summary.get("credit_amount").toString())).isEqualByComparingTo("0.00");
        // 原凭证红冲占用 + 目标记录 A 联动（REV_GENERATED + reversal_date）
        assertThat(jdbc.queryForObject(
                "SELECT reversal_status FROM voucher WHERE id = ?", String.class, original)).isEqualTo("REVERSED");
        Map<String, Object> target = jdbc.queryForMap(
                "SELECT accounting_status, reversal_date FROM target_record WHERE id = ?", originalTarget);
        assertThat(target.get("accounting_status")).isEqualTo("REV_GENERATED");
        assertThat(target.get("reversal_date")).isEqualTo(java.sql.Date.valueOf(TEST_DATE));
        // 审计留痕（红线 10，同事务）
        Integer audits = jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE action = 'REVERSE' AND object_type = 'VOUCHER' AND object_id = ?",
                Integer.class, String.valueOf(original));
        assertThat(audits).isEqualTo(1);
        // 重算比对一致
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    @Test
    void 数据驱动冲销_归属取消记录B_会计日期取取消日期() {
        long releaseId = releaseWithContent(snapshotJson(true));
        long original = postVoucherWithSnapshot(TEST_DATE, releaseId, null);
        markTargetGenerated(original);
        LocalDate cancelDate = LocalDate.of(2099, 2, 10);
        jdbc.update("INSERT INTO batch_job (job_type, status) VALUES ('ACCOUNTING_REVERSAL', 'RUNNING')");
        long batchId = jdbc.queryForObject("SELECT max(id) FROM batch_job", Long.class);

        ReversalResult result = reversalService.reverse(dataDrivenCommand(original, cancelDate, batchId));

        var head = postingService.queryVoucher(result.reversalVoucherId()).orElseThrow();
        // 数据驱动：V' 归属取消记录 B（reversalTargetRecordId）、event_id = 冲销事件、batch_id 落执行批
        assertThat(head.targetRecordId()).isNotNull().isNotEqualTo(head.reversalOfVoucherId());
        assertThat(head.eventId()).isEqualTo(991002L);
        assertThat(head.batchId()).isEqualTo(batchId);
        assertThat(head.accountingDate()).isEqualTo(cancelDate);
        assertThat(head.accountingMonth()).isEqualTo("209902");
        // 红冲落在取消发生期间：12 月（此处 2 月）维度负发生额，原月事实零改写（下方跨月用例同源）
        Map<String, Object> cancelMonth = summaryOfMonth("209902");
        assertThat(new BigDecimal(cancelMonth.get("debit_amount").toString())).isEqualByComparingTo("-100.00");
    }

    // ------------------------------------------------------------- 先到先得（§6.5 条 1）

    @Test
    void 人工与数据驱动并发冲同一原凭证_仅一张成功() throws Exception {
        long releaseId = releaseWithContent(snapshotJson(true));
        long original = postVoucherWithSnapshot(TEST_DATE, releaseId, null);
        markTargetGenerated(original);
        // 数据驱动侧批次行（V' 落库 batch_id FK 引用；与「数据驱动冲销」用例同款夹具）
        jdbc.update("INSERT INTO batch_job (job_type, status) VALUES ('ACCOUNTING_REVERSAL', 'RUNNING')");
        long dataBatchId = jdbc.queryForObject("SELECT max(id) FROM batch_job", Long.class);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<String> outcomes = new CopyOnWriteArrayList<>();
        Runnable manual = () -> {
            try {
                start.await();
                outcomes.add("MANUAL_OK:" + reversalService
                        .reverse(manualCommand(original, TEST_DATE)).reversalVoucherId());
            } catch (BizException e) {
                outcomes.add("MANUAL_FAIL:" + e.getCode());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable t) {
                outcomes.add("MANUAL_EX:" + t.getClass().getSimpleName() + ":" + t.getMessage());
            }
        };
        Runnable dataDriven = () -> {
            try {
                start.await();
                outcomes.add("DATA_OK:" + reversalService
                        .reverse(dataDrivenCommand(original, LocalDate.of(2099, 2, 10), dataBatchId))
                        .reversalVoucherId());
            } catch (BizException e) {
                outcomes.add("DATA_FAIL:" + e.getCode());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable t) {
                outcomes.add("DATA_EX:" + t.getClass().getSimpleName() + ":" + t.getMessage());
            }
        };
        pool.submit(manual);
        pool.submit(dataDriven);
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();

        // 先到先得：恰好一方成功，另一方 409
        assertThat(outcomes).hasSize(2);
        assertThat(outcomes.stream().filter(o -> o.contains("_OK"))).hasSize(1);
        assertThat("outcomes=" + outcomes)
                .contains("POST_VOUCHER_ALREADY_REVERSED");
        // 有效红冲唯一：V' 仅一张（uk_voucher_reversal_active）
        Integer reversalCount = jdbc.queryForObject(
                "SELECT count(*) FROM voucher WHERE reversal_of_voucher_id = ? AND effective_status <> 'ROLLED_BACK'",
                Integer.class, original);
        assertThat(reversalCount).isEqualTo(1);
        // 目标记录 A 状态一致（成功方联动，失败方事务回滚）
        assertThat(jdbc.queryForObject(
                "SELECT accounting_status FROM target_record WHERE id = (SELECT target_record_id FROM voucher WHERE id = ?)",
                String.class, original)).isEqualTo("REV_GENERATED");
    }

    @Test
    void 重复红冲拒绝() {
        long releaseId = releaseWithContent(snapshotJson(true));
        long original = postVoucherWithSnapshot(TEST_DATE, releaseId, null);
        markTargetGenerated(original);
        reversalService.reverse(manualCommand(original, TEST_DATE));

        assertThatThrownBy(() -> reversalService.reverse(manualCommand(original, TEST_DATE)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_VOUCHER_ALREADY_REVERSED"));
    }

    @Test
    void 红冲凭证不得再次红冲() {
        long releaseId = releaseWithContent(snapshotJson(true));
        long original = postVoucherWithSnapshot(TEST_DATE, releaseId, null);
        markTargetGenerated(original);
        ReversalResult first = reversalService.reverse(manualCommand(original, TEST_DATE));

        assertThatThrownBy(() -> reversalService.reverse(manualCommand(first.reversalVoucherId(), TEST_DATE)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_REVERSAL_OF_REVERSAL_FORBIDDEN"));
    }

    // ------------------------------------------------------------- 期间正确性（§6.5 条 7）

    @Test
    void 跨月红冲_原月事实零改写_红冲月负发生额() {
        LocalDate november = LocalDate.of(2099, 11, 1);
        long releaseId = releaseWithContent(snapshotJson(true));
        long original = postVoucherWithSnapshot(november, releaseId, null);
        markTargetGenerated(original);
        // 11 月正向发生额落定
        Map<String, Object> before = summaryOfMonth("209911");
        assertThat(new BigDecimal(before.get("debit_amount").toString())).isEqualByComparingTo("100.00");

        // 跨月红冲：红冲日期 12 月
        reversalService.reverse(manualCommand(original, LocalDate.of(2099, 12, 5)));

        // 原月（11 月）事实零改写
        Map<String, Object> novemberRow = summaryOfMonth("209911");
        assertThat(new BigDecimal(novemberRow.get("debit_amount").toString())).isEqualByComparingTo("100.00");
        assertThat(new BigDecimal(novemberRow.get("credit_amount").toString())).isEqualByComparingTo("100.00");
        // 红冲月（12 月）负发生额
        Map<String, Object> december = summaryOfMonth("209912");
        assertThat(new BigDecimal(december.get("debit_amount").toString())).isEqualByComparingTo("-100.00");
        assertThat(new BigDecimal(december.get("credit_amount").toString())).isEqualByComparingTo("-100.00");
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    // ------------------------------------------------------------- 快照版本隔离（红线 4/6）

    @Test
    void 快照版本隔离_改版后红冲历史凭证仍按原结构取反() {
        // V1 生成时快照 v1：AMT reversal_flag=true
        long releaseV1 = releaseWithContent(snapshotJson(true));
        long original = postVoucherWithSnapshot(TEST_DATE, releaseV1, null);
        markTargetGenerated(original);
        // 规则修正：新建 v2 快照（AMT reversal_flag=false）——不影响历史凭证红冲
        releaseWithContent(snapshotJson(false));

        ReversalResult result = reversalService.reverse(manualCommand(original, TEST_DATE));

        // V' 按原快照 v1 取反（AMT=-100.00），不按当前凭证表重算（红线 4/6）
        assertThat(attrsMapOf(result.reversalVoucherId())).containsEntry("AMT", "-100.00");
        // V' 固定引用 V1 生成时快照
        assertThat(postingService.queryVoucher(result.reversalVoucherId()).orElseThrow().ruleReleaseId())
                .isEqualTo(releaseV1);
    }

    // ------------------------------------------------------------- 手工凭证红冲（§6.5 条 6）

    @Test
    void 手工凭证红冲_沿用MAN族_无目标联动_attrs全复制() {
        long voucherId = postingService.post(manualDraft(TEST_DATE)).voucherId();
        // 模拟 task-11 复核通过（PENDING → APPROVED + EFFECTIVE）后红冲
        jdbc.update("UPDATE voucher SET review_status = 'APPROVED', effective_status = 'EFFECTIVE' WHERE id = ?",
                voucherId);
        projectionService.apply(voucherId, Map.of("TID", "tpl-man"));

        ReversalResult result = reversalService.reverse(manualCommand(voucherId, TEST_DATE));

        var head = postingService.queryVoucher(result.reversalVoucherId()).orElseThrow();
        // 编号族沿用原凭证（MAN），无目标记录联动（target_record_id 复制原凭证 = null）
        assertThat(head.voucherNo()).startsWith("MAN-" + TEST_MONTH + "-");
        assertThat(head.targetRecordId()).isNull();
        // 无发布快照：分录金额取反、动态字段无（manualDraft 无 attrs）
        var lines = postingService.queryLines(result.reversalVoucherId());
        assertThat(lines).hasSize(2).allSatisfy(l -> assertThat(l.amount()).isLessThan(BigDecimal.ZERO));
        assertThat(head.ruleReleaseId()).isNull();
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    // ------------------------------------------------------------- 前置校验

    @Test
    void 未生效凭证不可红冲_日期缺失拒绝() {
        long voucherId = postingService.post(manualDraft(TEST_DATE)).voucherId();
        // 未复核（INACTIVE）不可红冲
        assertThatThrownBy(() -> reversalService.reverse(manualCommand(voucherId, TEST_DATE)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_REVERSAL_NOT_EFFECTIVE"));
        // 红冲日期缺失
        assertThatThrownBy(() -> reversalService.reverse(
                new ReversalCommand(voucherId, null, OPERATOR, null, null, null, null)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_REVERSAL_DATE_REQUIRED"));
    }
}
