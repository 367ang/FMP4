package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.api.AccountingBatchCreateRequest;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P4 首轮基准集成测试（任务包 13 / issue 13：5,000 条 / 10 分钟目标；M4 验收材料输入）。
 *
 * <p>运行模式：{@code M3PerformanceIT} 同款——本机直连真实 PG（环境变量 {@code DB_URL}
 * 指向独立基准库 {@code fmp_bench_dev}，全新库，跑完可 DROP），通过环境变量
 * {@code BENCH_IT_LOCAL=true} 显式启用；常规 {@code mvn verify}（含 CI）未设置开关即跳过，
 * 不拖慢门禁（CI 不登记 BENCH_IT_LOCAL 开关）。
 *
 * <p>场景（service 层直调，不经 HTTP）：programmatic 批量插入 {@value #RECORD_COUNT} 条目标记录
 * （target_record + tgt_pay_order，M3 同款批量插入，<b>插入不计入计时</b>）→
 * {@link AccountingBatchService#create} 创建执行批 → {@code batchWorker.tick()} 同步逐条正向处理
 * （分类匹配 → 分录取值 → 校验 → 凭证落库 → 同事务投影 APPLY → CAS GENERATED 全链）→
 * 计时断言总耗时 &lt; 10 分钟（{@code BENCH_MAX_MINUTES} 环境参数可覆盖，默认 10）。
 *
 * <p>断言维度：总耗时阈值、批次统计口径（batch_job/batch_item 唯一来源：SUCCEEDED 5,000、
 * 失败 0）、目标记录全部 GENERATED（红线 5 CAS）、凭证借贷合计相等（账务平衡）、
 * 投影重算比对（{@link ProjectionService#verifyIntegrity()} 空差异——基准跑完账必须平）。
 * 吞吐（条/秒）输出到日志归档，供 M4 验收报告登记。
 *
 * <p>基准环境参数登记（首轮实测 2026-11-22，M3-验收报告格式；以后每轮基准更新本块）：
 * <pre>
 * CPU           Apple M1 Pro（8 核：6 性能 + 2 能效）
 * 内存          16 GB
 * JDK           openjdk 21.0.13（Homebrew openjdk@21，aarch64）
 * PostgreSQL    16.16（Homebrew，本机直连 localhost:5432，独立库 fmp_bench_dev）
 * 数据分布      单日（2099-01-15）5,000 条 PAY_ORDER 目标记录，金额 100～149 元共 50 档
 *               均匀分布，币种 CNY，accounting_status 全 NEW
 * 规则复杂度    单会计分类 × 2 分录规则（借 1002 / 贷 2202）：金额 SOURCE_FIELD 取值、
 *               科目/方向 CONSTANT、摘要/单据号 SOURCE_FIELD；零自定义 SQL、零条件组过滤
 * 并发 worker   1（BatchWorker 单实例、单批次串行逐条短事务，无多实例并发）
 * 代码版本      分支 p4/core-chain（合并 main 后）@ 6cef87c
 * </pre>
 */
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.accounting.service.AccountingBenchmarkIT#isBenchEnabled",
        disabledReason = "未设置 BENCH_IT_LOCAL=true，跳过 P4 首轮基准测试（常规 mvn verify 不拖慢门禁）")
class AccountingBenchmarkIT extends AbstractPostingIT {

    private static final Logger log = LoggerFactory.getLogger(AccountingBenchmarkIT.class);

    /** 基准样本量（任务包 13：5,000 条） */
    private static final int RECORD_COUNT = 5000;

    /** 正向事件 ID（AccountingBatchIT 同款夹具约定） */
    private static final long FORWARD_EVENT_ID = 993001L;

    /** 基准目标记录 biz_no 前缀（清理与统计定位） */
    private static final String BIZ_PREFIX = "BENCH-";

    /** 首轮基准登记的代码版本（与类注释环境参数块同步维护） */
    private static final String CODE_VERSION = "p4/core-chain @ 6cef87c（合并 main 后）";

    static boolean isBenchEnabled() {
        return "true".equalsIgnoreCase(System.getenv("BENCH_IT_LOCAL"));
    }

    @Autowired
    private AccountingBatchService batchService;
    @Autowired
    private com.fmp.accounting.job.service.BatchWorker batchWorker;
    @Autowired
    private com.fmp.accounting.job.service.BatchRuntime batchRuntime;
    @Autowired
    private ProjectionService projectionService;

    @BeforeEach
    void cleanBenchmarkRecords() {
        // 基准库残留隔离：先清子表（target_record_history 同为 target_record 子表，
        // 残留历史行触发 FK 违规），再清本夹具的目标记录
        // （AbstractPostingIT.cleanAll 已清理 posting 属主表与批处理表）
        jdbc.update("DELETE FROM target_record_history");
        jdbc.update("DELETE FROM tgt_pay_order");
        jdbc.update("DELETE FROM target_record WHERE target_type = 'PAY_ORDER'");
    }

    @Test
    void 基准_5000条正向全链路_十分钟内完成() throws Exception {
        // ===== 夹具（不计入计时）：科目 + 正向事件级快照 + 5,000 条目标记录批量插入 =====
        ensureSubject("1002");
        ensureSubject("2202");
        long fwdEventRel = forwardEventRelease("amount", null);
        long sourceRel = payOrderSourceRelease();

        long prepStart = System.nanoTime();
        insertBenchmarkRecords();
        long prepMillis = (System.nanoTime() - prepStart) / 1_000_000;

        // ===== 计时口径：执行批创建（service 层直调）→ worker 逐条正向处理 → 批次终态 =====
        // 显式 tick 与 @Scheduled 工作循环（AbstractPostingIT 开启）可能竞争认领：显式 tick
        // 空转返回时批次由调度线程同步处理，故循环驱动 + 轮询终态，计时覆盖创建到终态全程
        long startNanos = System.nanoTime();
        long batchId = batchService.create(new AccountingBatchCreateRequest(
                fwdEventRel, sourceRel, FORWARD_EVENT_ID, TEST_DATE, TEST_DATE, false,
                "bench-" + UUID.randomUUID(), OPERATOR)).batchId();
        batchWorker.tick();
        while (!isBatchTerminal(batchId)) {
            Thread.sleep(50);
            batchWorker.tick();
        }
        long elapsedSeconds = (System.nanoTime() - startNanos) / 1_000_000_000;

        // ===== 批次统计口径（batch_job/batch_item 唯一来源）：全部成功、零失败 =====
        var view = batchRuntime.status(batchId);
        assertThat(view.job().getStatus())
                .isEqualTo(com.fmp.accounting.job.domain.BatchStatus.SUCCEEDED);
        assertThat(view.itemStatistics().succeeded()).isEqualTo(RECORD_COUNT);
        assertThat(view.itemStatistics().failed()).isZero();
        assertThat(view.itemStatistics().pending()).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM batch_item WHERE batch_id = ? AND status = 'FAILED'",
                Integer.class, batchId)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM accounting_attempt WHERE batch_id = ? AND status = 'SUCCEEDED'",
                Integer.class, batchId)).isEqualTo(RECORD_COUNT);

        // ===== 正确性断言：目标全部 GENERATED（红线 5 CAS）、凭证与分录一一对应 =====
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM target_record WHERE target_type = 'PAY_ORDER' "
                        + "AND accounting_status = 'GENERATED'", Integer.class)).isEqualTo(RECORD_COUNT);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM voucher WHERE batch_id = ? AND entry_kind = 'NORMAL'",
                Integer.class, batchId)).isEqualTo(RECORD_COUNT);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM entry_line", Integer.class)).isEqualTo(RECORD_COUNT * 2);

        // ===== 账务平衡：借贷合计相等且等于来源金额合计（金额 50 档均匀分布） =====
        BigDecimal expectedTotal = BigDecimal.ZERO;
        for (int i = 0; i < RECORD_COUNT; i++) {
            expectedTotal = expectedTotal.add(new BigDecimal((100 + i % 50) + ".00"));
        }
        BigDecimal debitTotal = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM entry_line WHERE direction = 'DEBIT'",
                BigDecimal.class);
        BigDecimal creditTotal = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM entry_line WHERE direction = 'CREDIT'",
                BigDecimal.class);
        assertThat(debitTotal).isEqualByComparingTo(expectedTotal);
        assertThat(creditTotal).isEqualByComparingTo(expectedTotal);

        // ===== 投影重算比对（基准跑完账必须平）：投影 == SUM(有效分录)，空差异 =====
        assertThat(projectionService.verifyIntegrity()).isEmpty();

        // ===== 总耗时阈值断言（环境参数可覆盖：BENCH_MAX_MINUTES，默认 10 分钟） =====
        String maxMinutesEnv = System.getenv("BENCH_MAX_MINUTES");
        long maxMinutes = maxMinutesEnv == null || maxMinutesEnv.isBlank()
                ? 10 : Long.parseLong(maxMinutesEnv);
        assertThat(elapsedSeconds).as("执行批总耗时（秒）").isLessThan(maxMinutes * 60);

        // ===== 吞吐与环境参数输出（归档 M4 验收报告） =====
        double throughput = RECORD_COUNT / (elapsedSeconds > 0 ? elapsedSeconds : 1);
        log.info("[P4 首轮基准] 样本量={} 条 | 数据准备耗时={} ms（不计入计时） | 执行批总耗时={} s | "
                        + "吞吐={} 条/秒 | 阈值={} 分钟 | CPU={} 核 | JVM 最大堆={} MB | JDK={} | PG={} | "
                        + "规则复杂度=单分类×2 分录规则（SOURCE_FIELD/CONSTANT） | 并发 worker=1 | 代码版本={}",
                RECORD_COUNT, prepMillis, elapsedSeconds, String.format("%.1f", throughput), maxMinutes,
                Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / 1024 / 1024,
                System.getProperty("java.version"),
                jdbc.queryForObject("SELECT version()", String.class),
                CODE_VERSION);
    }

    // ===== 测试辅助 =====

    /** 批次是否已达终态（PENDING/RUNNING 之外的 job 状态） */
    private boolean isBatchTerminal(long batchId) {
        String status = jdbc.queryForObject(
                "SELECT status FROM batch_job WHERE id = ?", String.class, batchId);
        return !"PENDING".equals(status) && !"RUNNING".equals(status);
    }

    /** 批量插入 {@value #RECORD_COUNT} 条目标记录（target_record + tgt_pay_order，M3 同款批量口径）：
     *  金额 100～149 元 50 档均匀分布（数据分布环境参数），单日 TEST_DATE，全部 NEW。 */
    private void insertBenchmarkRecords() {
        List<Object[]> recordArgs = new ArrayList<>(RECORD_COUNT);
        for (int i = 0; i < RECORD_COUNT; i++) {
            String bizNo = BIZ_PREFIX + String.format("%05d", i);
            recordArgs.add(new Object[]{bizNo, TEST_DATE,
                    "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + i});
        }
        jdbc.batchUpdate("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, ?, 'NEW',
                        (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, recordArgs);
        List<Object[]> orderArgs = new ArrayList<>(RECORD_COUNT);
        for (int i = 0; i < RECORD_COUNT; i++) {
            orderArgs.add(new Object[]{TEST_DATE, (100 + i % 50) + ".00",
                    BIZ_PREFIX + String.format("%05d", i)});
        }
        jdbc.batchUpdate("""
                INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction, currency)
                SELECT id, ?, ?, 'PAY', 'CNY' FROM target_record WHERE biz_no = ?
                """, orderArgs);
    }

    /** A 表事件来源快照（AccountingBatchIT 同款：空条件组 = 命中全部 NEW） */
    private long payOrderSourceRelease() {
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'event_source', 992002, COALESCE(MAX(version_no), 0) + 1,
                       CAST(? AS jsonb), CAST(? AS jsonb), 'bench-sel-hash-a', DATE '2026-01-01', 'it-bench'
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

    /** 正向事件级快照（AccountingBatchIT 同款 03BE 定稿格式：单分类 × 借贷两条分录规则，
     *  金额 SOURCE_FIELD 取值、科目/方向 CONSTANT、摘要/单据号 SOURCE_FIELD）。 */
    private long forwardEventRelease(String amountField, String filterCondition) {
        String classFilter = filterCondition == null ? "null" : """
                {"code":"G-AMT","name":"金额过滤","logic":"AND","conditions":%s,"subGroups":[]}"""
                .formatted(filterCondition);
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', 993004, COALESCE(MAX(version_no), 0) + 1,
                       CAST(? AS jsonb), CAST(? AS jsonb), 'bench-fwd-ev-hash', DATE '2026-01-01', 'it-bench'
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

    /** 末级生效科目夹具（幂等；与黄金配置科目编码对齐） */
    private void ensureSubject(String code) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                SELECT ?, '基准测试科目', 3, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN'
                WHERE NOT EXISTS (SELECT 1 FROM subject WHERE code = ?)
                """, code, code);
    }
}
