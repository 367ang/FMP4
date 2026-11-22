package com.fmp.accounting.posting.service;

import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryKind;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherFamily;
import com.fmp.accounting.shared.api.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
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
 * 投影三表集成测试（P4-08；真实 PostgreSQL）。
 *
 * <p>S1 级账务验收用例（任务包 08 DoD）：多凭证共享行累加、红冲归零、回滚冲减、幂等重放、
 * 并发 upsert、唯一约束触发；「投影可重算」在重放/反向/漂移各场景后断言
 * {@code 投影 == SUM(有效分录)}（verifyIntegrity 空差异）。
 *
 * <p>维度值由调用方（本测试模拟执行批/复核方）按凭证表汇总字段提取传入，
 * 红冲凭证负数分录按自身维度 APPLY 负向值（R1 表示，无借贷互换）。
 */
class ProjectionServiceIT extends AbstractPostingIT {

    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;
    @Autowired
    private PlatformTransactionManager transactionManager;

    /** 维度值（模拟凭证表汇总字段提取结果；同凭证族共享维度） */
    private static Map<String, String> dimension(String amount) {
        return Map.of("TID", "tpl-1", "AMT", amount);
    }

    private long postAndApply(LocalDate date, Map<String, String> dimension) {
        long voucherId = postingService.post(systemDraft(date)).voucherId();
        projectionService.apply(voucherId, dimension);
        return voucherId;
    }

    // ------------------------------------------------------------- 累加与幂等（§7.6-6）

    @Test
    void 多凭证共享维度_两表各自累加() {
        long first = postAndApply(TEST_DATE, dimension("100.00"));
        long second = postAndApply(TEST_DATE, dimension("100.00"));

        Map<String, Object> summary = jdbc.queryForMap(
                "SELECT debit_amount, credit_amount FROM entry_daily_summary WHERE accounting_date = ?",
                TEST_DATE);
        // 两张凭证各借 100 贷 100：同维度单行累加 200/200
        assertThat(new BigDecimal(summary.get("debit_amount").toString())).isEqualByComparingTo("200.00");
        assertThat(new BigDecimal(summary.get("credit_amount").toString())).isEqualByComparingTo("200.00");

        Integer subjectRows = jdbc.queryForObject(
                "SELECT count(*) FROM subject_daily_activity WHERE accounting_date = ?", Integer.class, TEST_DATE);
        // 两凭证共用随机科目不同——每凭证自己科目各一行（共享行累加在 entry_daily 维度上验证）
        assertThat(subjectRows).isEqualTo(2);
        assertThat(postingService.queryVoucher(first)).isPresent();
        assertThat(postingService.queryVoucher(second)).isPresent();
    }

    @Test
    void 幂等重放_只生效一次() {
        long voucherId = postAndApply(TEST_DATE, dimension("100.00"));
        projectionService.apply(voucherId, dimension("100.00"));
        projectionService.apply(voucherId, dimension("100.00"));

        BigDecimal debit = jdbc.queryForObject(
                "SELECT debit_amount FROM entry_daily_summary WHERE accounting_date = ?", BigDecimal.class, TEST_DATE);
        assertThat(debit).isEqualByComparingTo("100.00");
        // 台账仅一行 APPLY
        Integer ledgerRows = jdbc.queryForObject(
                "SELECT count(*) FROM projection_ledger WHERE voucher_id = ?", Integer.class, voucherId);
        assertThat(ledgerRows).isEqualTo(1);
        // 重放后重算比对仍一致
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    @Test
    void kill恢复_中断回滚零残留_重放后重算比对一致() {
        // 模拟进程 kill：凭证+投影同一本地事务内被中断（异常回滚），库中零残留（红线 3 原子性）
        long voucherId = postingService.post(systemDraft(TEST_DATE)).voucherId();
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).execute(status -> {
            projectionService.apply(voucherId, dimension("100.00"));
            throw new IllegalStateException("模拟执行批进程 kill，事务中断");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM projection_ledger WHERE voucher_id = ?", Integer.class, voucherId)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM entry_daily_summary WHERE accounting_date = ?", Integer.class, TEST_DATE)).isZero();

        // 恢复重放：幂等抢占与台账唯一兜底，只生效一次；重算比对一致
        projectionService.apply(voucherId, dimension("100.00"));
        BigDecimal debit = jdbc.queryForObject(
                "SELECT debit_amount FROM entry_daily_summary WHERE accounting_date = ?", BigDecimal.class, TEST_DATE);
        assertThat(debit).isEqualByComparingTo("100.00");
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    // ------------------------------------------------------------- 红冲归零（§6.5 / R1 表示）

    @Test
    void 红冲负数APPLY_同期净零() {
        long positive = postAndApply(TEST_DATE, dimension("100.00"));
        // 冲销凭证：复制原凭证取反（负数同向），落库后按自身维度 APPLY 负向值
        long negative = postingService.post(reversalDraft(positive)).voucherId();
        projectionService.apply(negative, dimension("100.00"));

        Map<String, Object> summary = jdbc.queryForMap(
                "SELECT debit_amount, credit_amount FROM entry_daily_summary WHERE accounting_date = ?", TEST_DATE);
        assertThat(new BigDecimal(summary.get("debit_amount").toString())).isEqualByComparingTo("0.00");
        assertThat(new BigDecimal(summary.get("credit_amount").toString())).isEqualByComparingTo("0.00");
        // 台账两行 APPLY（V+ 与 V' 各自一行，无 REVERSE）
        Integer ledgerRows = jdbc.queryForObject("SELECT count(*) FROM projection_ledger", Integer.class);
        assertThat(ledgerRows).isEqualTo(2);
        // 红冲归零后重算比对一致
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    // ------------------------------------------------------------- 回滚冲减（§6.4）

    @Test
    void 财务回滚REVERSE_对称冲减_重试不重复() {
        long voucherId = postAndApply(TEST_DATE, dimension("100.00"));
        // 模拟回滚命令前置状态（task-09 完整实现）：原凭证逻辑失效
        jdbc.update("UPDATE voucher SET effective_status = 'ROLLED_BACK' WHERE id = ?", voucherId);
        projectionService.reverse(voucherId, dimension("100.00"));

        Map<String, Object> summary = jdbc.queryForMap(
                "SELECT debit_amount, credit_amount FROM entry_daily_summary WHERE accounting_date = ?", TEST_DATE);
        assertThat(new BigDecimal(summary.get("debit_amount").toString())).isEqualByComparingTo("0.00");
        assertThat(new BigDecimal(summary.get("credit_amount").toString())).isEqualByComparingTo("0.00");
        // 台账 APPLY + REVERSE 两行
        Integer ledgerRows = jdbc.queryForObject(
                "SELECT count(*) FROM projection_ledger WHERE voucher_id = ?", Integer.class, voucherId);
        assertThat(ledgerRows).isEqualTo(2);
        // 回滚重试不重复冲减（幂等抢占跳过）
        projectionService.reverse(voucherId, dimension("100.00"));
        BigDecimal debit = jdbc.queryForObject(
                "SELECT debit_amount FROM entry_daily_summary WHERE accounting_date = ?", BigDecimal.class, TEST_DATE);
        assertThat(debit).isEqualByComparingTo("0.00");
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    @Test
    void 反向后重算比对_重放不复活投影() {
        long voucherId = postAndApply(TEST_DATE, dimension("100.00"));
        jdbc.update("UPDATE voucher SET effective_status = 'ROLLED_BACK' WHERE id = ?", voucherId);
        projectionService.reverse(voucherId, dimension("100.00"));
        // REVERSE 之后再 APPLY：APPLY 台账已存在（抢占失败），投影不复活
        projectionService.apply(voucherId, dimension("100.00"));
        BigDecimal debit = jdbc.queryForObject(
                "SELECT debit_amount FROM entry_daily_summary WHERE accounting_date = ?", BigDecimal.class, TEST_DATE);
        assertThat(debit).isEqualByComparingTo("0.00");
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    @Test
    void 未正向投影_反向冲减拒绝() {
        long voucherId = postingService.post(systemDraft(TEST_DATE)).voucherId();
        assertThatThrownBy(() -> projectionService.reverse(voucherId, dimension("100.00")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_PROJECTION_REVERSE_WITHOUT_APPLY"));
    }

    @Test
    void 维度缺失_拒绝投影() {
        long voucherId = postingService.post(systemDraft(TEST_DATE)).voucherId();
        assertThatThrownBy(() -> projectionService.apply(voucherId, Map.of()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_PROJECTION_DIMENSION_REQUIRED"));
        // 拒绝后无台账残留（同事务拒绝）
        Integer ledgerRows = jdbc.queryForObject("SELECT count(*) FROM projection_ledger", Integer.class);
        assertThat(ledgerRows).isZero();
    }

    // ------------------------------------------------------------- 并发 upsert 与唯一约束

    @Test
    void 并发upsert_同维度累加正确() throws Exception {
        int threads = 8;
        // 前置数据主线程串行构建，线程内只竞争投影
        List<Long> voucherIds = new ArrayList<>(threads);
        for (int i = 0; i < threads; i++) {
            voucherIds.add(postingService.post(systemDraft(TEST_DATE)).voucherId());
        }

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> failures = new CopyOnWriteArrayList<>();
        for (Long voucherId : voucherIds) {
            pool.submit(() -> {
                try {
                    start.await();
                    projectionService.apply(voucherId, dimension("100.00"));
                } catch (Throwable t) {
                    failures.add(t);
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        assertThat(failures).isEmpty();

        BigDecimal debit = jdbc.queryForObject(
                "SELECT debit_amount FROM entry_daily_summary WHERE accounting_date = ?", BigDecimal.class, TEST_DATE);
        assertThat(debit).isEqualByComparingTo("800.00");
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }

    @Test
    void 台账唯一约束_重复APPLY直插拒绝() {
        long voucherId = postAndApply(TEST_DATE, dimension("100.00"));
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO projection_ledger (voucher_id, operation) VALUES (?, 'APPLY')", voucherId))
                .isInstanceOf(DuplicateKeyException.class);
    }

    // ------------------------------------------------------------- 重算比对与完整性

    @Test
    void 人为漂移_verifyIntegrity报差异() {
        postAndApply(TEST_DATE, dimension("100.00"));
        assertThat(projectionService.verifyIntegrity()).isEmpty();
        // 直改投影表制造漂移（模拟 S1 异常）
        jdbc.update("UPDATE subject_daily_activity SET debit_amount = debit_amount + 5 WHERE accounting_date = ?",
                TEST_DATE);
        List<String> diffs = projectionService.verifyIntegrity();
        assertThat(diffs).hasSize(1).first().asString().contains("科目日发生差异");
    }

    @Test
    void EFFECTIVE凭证缺APPLY台账_完整性报差异() {
        long voucherId = postingService.post(systemDraft(TEST_DATE)).voucherId();
        // 直删台账模拟投影漏写
        jdbc.update("INSERT INTO projection_ledger (voucher_id, operation) VALUES (?, 'APPLY')", voucherId);
        jdbc.update("DELETE FROM projection_ledger WHERE voucher_id = ?", voucherId);
        List<String> diffs = projectionService.verifyIntegrity();
        assertThat(diffs).hasSize(1).first().asString().contains("缺APPLY台账");
    }

    // ------------------------------------------------------------- 维度哈希确定性

    @Test
    void 同维度同哈希_不同值不同哈希() {
        long first = postAndApply(TEST_DATE, dimension("100.00"));
        // 第二张凭证落库（不同金额维度）→ 维度行不同
        long secondVoucher = postingService.post(systemDraft(TEST_DATE)).voucherId();
        projectionService.apply(secondVoucher, dimension("200.00"));

        Integer rows = jdbc.queryForObject(
                "SELECT count(*) FROM entry_daily_summary WHERE accounting_date = ?", Integer.class, TEST_DATE);
        // 100.00 与 200.00 维度哈希不同 → 两行（维度唯一键生效）
        assertThat(rows).isEqualTo(2);
        Integer hashes = jdbc.queryForObject(
                "SELECT count(DISTINCT dimension_hash) FROM entry_daily_summary WHERE accounting_date = ?",
                Integer.class, TEST_DATE);
        assertThat(hashes).isEqualTo(2);
        // 重放同维度凭证（first 已 APPLY 不可重复）——用同一维度新凭证落库并投影，仍并入第一行
        long third = postingService.post(systemDraft(TEST_DATE)).voucherId();
        projectionService.apply(third, dimension("100.00"));
        Integer rowsAfter = jdbc.queryForObject(
                "SELECT count(*) FROM entry_daily_summary WHERE accounting_date = ?", Integer.class, TEST_DATE);
        assertThat(rowsAfter).isEqualTo(2);
        assertThat(postingService.queryVoucher(first)).isPresent();
    }

    // ------------------------------------------------------------- 红冲负数行科目维度

    @Test
    void 红冲负数行_科目维度负向累加() {
        long positive = postAndApply(TEST_DATE, dimension("100.00"));
        Long positiveSubject = jdbc.queryForObject(
                "SELECT subject_id FROM subject_daily_activity WHERE accounting_date = ? LIMIT 1", Long.class, TEST_DATE);
        // 冲销凭证科目与原凭证不同（reversalDraft 自建科目），负数行按自身维度落负值
        long negative = postingService.post(reversalDraft(positive)).voucherId();
        projectionService.apply(negative, dimension("100.00"));

        Integer negativeRows = jdbc.queryForObject(
                "SELECT count(*) FROM subject_daily_activity WHERE accounting_date = ? AND debit_amount < 0",
                Integer.class, TEST_DATE);
        assertThat(negativeRows).isEqualTo(1);
        // 正向行不受负行影响（不同科目维度）
        BigDecimal positiveDebit = jdbc.queryForObject(
                "SELECT debit_amount FROM subject_daily_activity WHERE subject_id = ?", BigDecimal.class, positiveSubject);
        assertThat(positiveDebit).isEqualByComparingTo("100.00");
    }

    // ------------------------------------------------------------- 防御：手工凭证不投影

    @Test
    void 落库不投影_仅显式调用生效() {
        // 手工凭证保存（PENDING+INACTIVE）不触发投影——投影由复核通过显式调用（task-11 编排）
        var result = postingService.post(manualDraft(TEST_DATE));

        Integer ledgerRows = jdbc.queryForObject(
                "SELECT count(*) FROM projection_ledger WHERE voucher_id = ?", Integer.class, result.voucherId());
        assertThat(ledgerRows).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM entry_daily_summary", Integer.class)).isZero();
        // 未投影凭证不进重算比对（无 APPLY 台账）
        assertThat(projectionService.verifyIntegrity()).isEmpty();
    }
}
