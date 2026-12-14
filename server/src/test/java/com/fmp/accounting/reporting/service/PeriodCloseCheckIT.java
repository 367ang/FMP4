package com.fmp.accounting.reporting.service;

import com.fmp.accounting.job.service.BatchRuntime;
import com.fmp.accounting.job.service.BatchWorker;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.posting.service.VoucherPostingService;
import com.fmp.accounting.reporting.api.PeriodCloseCheckCreatedResponse;
import com.fmp.accounting.reporting.api.PeriodCloseCheckCreateRequest;
import com.fmp.accounting.reporting.api.PeriodCloseCheckDetailResponse;
import com.fmp.accounting.reporting.api.PeriodCloseCheckItemResponse;
import com.fmp.accounting.shared.api.PageResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 关账检查集成测试（工单 14，S2 批次项 + S3 posting 写服务夹具；ADR-0007）：
 * 发起 → worker tick 同步认领处理 → run 终态；六类命中各至少一例、干净期间通过、
 * 提示项命中不阻断通过（GLOSSARY「提示项」——run 终态仅由阻断异常决定）、
 * 接口失败行按接收月归期、快照不可变（触发器拒绝 UPDATE/DELETE）、requestId 幂等、
 * 某类失败不影响其余五类且运行标 FAILED、重跑只补未完成类。
 */
class PeriodCloseCheckIT extends AbstractPostingIT {

    private static final LocalDate JAN_DATE = LocalDate.of(2099, 1, 15);
    private static final String PERIOD_JAN = "2099-01";
    private static final String PERIOD_DEC = "2098-12";

    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;
    @Autowired
    private PeriodCloseCheckService closeCheckService;
    @Autowired
    private BatchWorker batchWorker;
    @Autowired
    private BatchRuntime batchRuntime;

    /**
     * 本夹具自有数据清理（基类只清 posting 属主表）：close_check_* 四表与 CLOSE_CHECK 批次、
     * 种出的 CC- 目标记录与接口行链——快照/计数断言对期间输入计数敏感，残留即互染。
     * BeforeEach（用例隔离）与 AfterEach（用例后清库）共用：close_check_run.batch_id FK 引用
     * batch_job，残留会挡住 job 模块测试对 batch_job 的全表清理。
     */
    @BeforeEach
    @AfterEach
    void cleanCloseCheckData() {
        // 先把 CLOSE_CHECK 非终态批次压为终态：阻断后台 worker 继续认领
        jdbc.update("UPDATE batch_job SET status = 'FAILED' WHERE job_type = 'CLOSE_CHECK' "
                + "AND status NOT IN ('SUCCEEDED', 'FAILED')");
        // 快照不可变触发器同样拦截夹具清理：测试清理时临时禁用（仅本夹具，属主为本地测试库）
        jdbc.update("ALTER TABLE close_check_snapshot DISABLE TRIGGER trg_close_check_snapshot_immutable");
        try {
            jdbc.update("DELETE FROM close_check_snapshot");
        } finally {
            jdbc.update("ALTER TABLE close_check_snapshot ENABLE TRIGGER trg_close_check_snapshot_immutable");
        }
        jdbc.update("DELETE FROM close_check_summary");
        jdbc.update("DELETE FROM close_check_item");
        jdbc.update("DELETE FROM close_check_run");
        jdbc.update("DELETE FROM batch_item WHERE batch_id IN (SELECT id FROM batch_job WHERE job_type = 'CLOSE_CHECK')");
        jdbc.update("DELETE FROM job_run WHERE batch_id IN (SELECT id FROM batch_job WHERE job_type = 'CLOSE_CHECK')");
        // 并发许可按 batch 维度过滤：只清本夹具批次，不误删其它测试持有的许可行
        jdbc.update("DELETE FROM job_permit WHERE batch_id IN (SELECT id FROM batch_job WHERE job_type = 'CLOSE_CHECK')");
        jdbc.update("DELETE FROM batch_job WHERE job_type = 'CLOSE_CHECK'");
        // 目标记录与接口行链（先删引用方：target_record → interface_line → interface_header → ingest_request）；
        // 'PT-%' 为 posting 基类夹具产生的 NEW 目标记录（accounting_date 落 2099-01，残留即污染期间候选计数）。
        // 只清本夹具前缀：同库其它测试（如对账 IT 的 ORD-*）的残留不在清理范围——那类残留由断言口径
        // 以「运行前实测值 + 本次增量」相对化吸收（见 countTargetRecordsInPeriod / countNewTargetRecordsInPeriod），
        // 避免扩大清理范围误删其它测试仍在使用的数据。
        jdbc.update("DELETE FROM target_record WHERE biz_no LIKE 'CC-%' OR biz_no LIKE 'PT-%'");
        jdbc.update("DELETE FROM interface_line WHERE interface_code = 'PAY_ORDER' "
                + "AND source_record_key LIKE 'CC|PAY_ORDER|%'");
        jdbc.update("DELETE FROM interface_header WHERE source_system = 'it-close-check'");
        jdbc.update("DELETE FROM ingest_request WHERE source_system = 'it-close-check'");
    }

    // ------------------------------------------------------------- 基线：干净期间

    @Test
    void 干净期间_六类全PASSED_运行CHECK_PASSED_快照落库() {
        // 期间候选计数按「运行前实测值 + 本次增量」断言：同库其它测试类残留（如对账 IT 的 ORD-* NEW
        // 记录，accounting_date 同样落在 2099-01）不属本夹具清理范围，绝对计数会随执行顺序漂移。
        long targetRecordsBefore = countTargetRecordsInPeriod();
        long voucherId = postingService.post(systemDraft(JAN_DATE)).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));

        long runId = createAndRun(PERIOD_JAN, null);

        PeriodCloseCheckDetailResponse detail = closeCheckService.getById(runId);
        assertThat(detail.status()).isEqualTo("CHECK_PASSED");
        assertThat(detail.snapshot()).isNotNull();
        assertThat(detail.snapshot().period()).isEqualTo(PERIOD_JAN);
        assertThat(detail.snapshot().periodStart()).isEqualTo("2099-01-01");
        assertThat(detail.snapshot().periodEnd()).isEqualTo("2099-01-31");
        // 快照输入摘要：期间内 1 张凭证、0 张手工凭证；系统分录夹具新增的 1 条 NEW 目标记录
        // （分录来源完整性要求）即 UNGENERATED_RECORDS 提示项的输入；接口行 0 条
        assertThat(detail.snapshot().voucherCount()).isEqualTo(1);
        assertThat(detail.snapshot().manualVoucherCount()).isZero();
        assertThat(detail.snapshot().targetRecordCount()).isEqualTo(targetRecordsBefore + 1);
        assertThat(detail.snapshot().interfaceLineCount()).isZero();
        assertThat(detail.summaries()).hasSize(6);
        assertThat(detail.summaries()).allSatisfy(s -> assertThat(s.exception()).isZero());
        // 逐项全部 PASSED（无阻断异常；提示项命中不改变逐项状态，见专门用例）
        assertThat(closeCheckService.getItems(runId))
                .hasSize(6)
                .allSatisfy(i -> assertThat(i.status()).isEqualTo("PASSED"));
        // 检查「执行」成功与检查「结论」分离：批次 SUCCEEDED，run 携带业务结论
        assertThat(jdbc.queryForObject(
                "SELECT status FROM batch_job WHERE id = (SELECT batch_id FROM close_check_run WHERE id = ?)",
                String.class, runId)).isEqualTo("SUCCEEDED");
    }

    // ------------------------------------------------------------- 阻断类命中

    @Test
    void 未复核手工凭证命中_运行HAS_EXCEPTIONS_其余五类PASSED() {
        // 手工凭证保存后 PENDING + INACTIVE（复核流），期间内即命中未复核检查
        postingService.post(manualDraft(JAN_DATE));
        long voucherId = postingService.post(systemDraft(JAN_DATE)).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));

        long runId = createAndRun(PERIOD_JAN, null);

        PeriodCloseCheckDetailResponse detail = closeCheckService.getById(runId);
        assertThat(detail.status()).isEqualTo("HAS_EXCEPTIONS");
        var items = closeCheckService.getItems(runId);
        assertThat(items).hasSize(6);
        assertThat(items).anySatisfy(i -> {
            assertThat(i.checkType()).isEqualTo("UNREVIEWED_VOUCHERS");
            assertThat(i.status()).isEqualTo("EXCEPTION");
            assertThat(i.exception()).isEqualTo(1);
            assertThat(i.total()).isEqualTo(1);
            assertThat(i.resultMessage()).contains("MAN-").contains("未复核手工凭证");
        });
        // 其余五类 PASSED 且阻断异常计数 0（advisory 不在此约束——系统分录夹具自带
        // NEW 目标记录使 UNGENERATED_RECORDS 计入提示项，专门用例精确验证该口径）
        assertThat(items).filteredOn(i -> !i.checkType().equals("UNREVIEWED_VOUCHERS"))
                .allSatisfy(i -> {
                    assertThat(i.status()).isEqualTo("PASSED");
                    assertThat(i.exception()).isZero();
                });
    }

    @Test
    void 借贷不平凭证命中_出现即S1的检查保留() {
        long voucherId = postingService.post(systemDraft(JAN_DATE)).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
        // 借贷平衡触发器兜底下正常不出现：测试夹具禁用平衡触发器直改分录金额制造不平
        jdbc.update("ALTER TABLE entry_line DISABLE TRIGGER trg_entry_line_balance");
        try {
            jdbc.update("UPDATE entry_line SET amount = 60.00 WHERE voucher_id = ? AND direction = 'DEBIT'", voucherId);
        } finally {
            jdbc.update("ALTER TABLE entry_line ENABLE TRIGGER trg_entry_line_balance");
        }

        long runId = createAndRun(PERIOD_JAN, null);

        assertThat(closeCheckService.getById(runId).status()).isEqualTo("HAS_EXCEPTIONS");
        var item = itemOf(runId, "UNBALANCED_VOUCHERS");
        assertThat(item.status()).isEqualTo("EXCEPTION");
        assertThat(item.exception()).isEqualTo(1);
        assertThat(item.resultMessage()).contains("借").contains("贷").contains("≠");
    }

    @Test
    void 回滚投影不一致命中_已回滚凭证缺REVERSE台账() {
        long voucherId = postingService.post(systemDraft(JAN_DATE)).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
        // 财务回滚 = 逻辑失效 + 投影反向冲减；夹具只置失效、不补 REVERSE 台账（投影反向冲减未完成）
        jdbc.update("UPDATE voucher SET effective_status = 'ROLLED_BACK' WHERE id = ?", voucherId);

        long runId = createAndRun(PERIOD_JAN, null);

        assertThat(closeCheckService.getById(runId).status()).isEqualTo("HAS_EXCEPTIONS");
        var item = itemOf(runId, "ROLLBACK_PROJECTION_MISMATCH");
        assertThat(item.status()).isEqualTo("EXCEPTION");
        assertThat(item.exception()).isEqualTo(1);
        assertThat(item.total()).isEqualTo(1);
    }

    @Test
    void 生成失败记录命中_按会计日期归期() {
        seedTargetRecord("GENERATED_ERROR", JAN_DATE, "目标生成失败");

        long runId = createAndRun(PERIOD_JAN, null);

        assertThat(closeCheckService.getById(runId).status()).isEqualTo("HAS_EXCEPTIONS");
        var item = itemOf(runId, "GENERATED_ERROR_RECORDS");
        assertThat(item.status()).isEqualTo("EXCEPTION");
        assertThat(item.exception()).isEqualTo(1);
        assertThat(item.resultMessage()).contains("生成失败记录");
    }

    // ------------------------------------------------------------- 接口失败行（按接收月归期，ADR-0007）

    @Test
    void 接口失败行按接收月归期_业务月不同仅按received_at命中() {
        // 验证失败行 received_at 本月（2099-01）——本月检查命中
        seedInterfaceLine("REJECTED", "2099-01-10 08:00:00");
        // 同步失败行 received_at 上月（2098-12）——本月检查不命中，上月检查命中
        seedInterfaceLine("SYNC_FAILED", "2098-12-20 08:00:00");

        long janRun = createAndRun(PERIOD_JAN, null);
        var janItem = itemOf(janRun, "INTERFACE_FAILED_LINES");
        assertThat(janItem.status()).isEqualTo("EXCEPTION");
        // 候选 = received_at 落在本月的接口行；命中仅本月那条 REJECTED
        assertThat(janItem.total()).isEqualTo(1);
        assertThat(janItem.exception()).isEqualTo(1);
        assertThat(janItem.resultMessage()).contains("REJECTED").doesNotContain("SYNC_FAILED");

        long decRun = createAndRun(PERIOD_DEC, null);
        var decItem = itemOf(decRun, "INTERFACE_FAILED_LINES");
        assertThat(decItem.status()).isEqualTo("EXCEPTION");
        assertThat(decItem.exception()).isEqualTo(1);
        assertThat(decItem.resultMessage()).contains("SYNC_FAILED").doesNotContain("REJECTED");
    }

    // ------------------------------------------------------------- 提示项（不阻断通过）

    @Test
    void 未生成记录为提示项_命中不阻断通过() {
        // 月末未生成允许次日补：NEW 目标记录命中提示项，计入 advisory、不计入异常。
        // 同库其它测试类的 NEW 残留同样落在 2099-01，故以「运行前实测值 + 本次增量」断言。
        long newRecordsBefore = countNewTargetRecordsInPeriod();
        seedTargetRecord("NEW", JAN_DATE, null);

        long runId = createAndRun(PERIOD_JAN, null);

        PeriodCloseCheckDetailResponse detail = closeCheckService.getById(runId);
        // 口径（GLOSSARY「提示项」）：仅提示项命中 → 运行仍 CHECK_PASSED（仅阻断异常决定 HAS_EXCEPTIONS）
        assertThat(detail.status()).isEqualTo("CHECK_PASSED");
        var item = itemOf(runId, "UNGENERATED_RECORDS");
        assertThat(item.status()).isEqualTo("PASSED");
        assertThat(item.advisory()).isEqualTo(newRecordsBefore + 1);
        assertThat(item.exception()).isZero();
        assertThat(item.resultMessage()).contains("提示").contains("不阻断");
        // summary 同步 advisory 计数、exception 为 0
        var summary = detail.summaries().stream()
                .filter(s -> s.checkType().equals("UNGENERATED_RECORDS")).findFirst().orElseThrow();
        assertThat(summary.advisory()).isEqualTo(newRecordsBefore + 1);
        assertThat(summary.exception()).isZero();
        assertThat(summary.total()).isEqualTo(newRecordsBefore + 1);
        assertThat(summary.passed()).isZero();
    }

    // ------------------------------------------------------------- 快照不可变（触发器兜底）

    @Test
    void 快照不可变_UPDATE与DELETE被触发器拒绝() {
        long runId = createAndRun(PERIOD_JAN, null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM close_check_snapshot WHERE run_id = ?",
                Long.class, runId)).isEqualTo(1);

        // ADR-0007：快照写入后不再更新——UPDATE/DELETE 一律被触发器拒绝
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE close_check_snapshot SET content_json = '{}'::jsonb WHERE run_id = ?", runId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("不可变");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM close_check_snapshot WHERE run_id = ?", runId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("不可变");
        // 快照原样保留
        assertThat(jdbc.queryForObject(
                "SELECT content_json->>'period' FROM close_check_snapshot WHERE run_id = ?",
                String.class, runId)).isEqualTo(PERIOD_JAN);
    }

    // ------------------------------------------------------------- requestId 幂等

    @Test
    void 重复requestId返回原运行_不重复建运行() {
        PeriodCloseCheckCreatedResponse first =
                closeCheckService.create(createRequest(PERIOD_JAN, "close-check-it-001"));
        PeriodCloseCheckCreatedResponse second =
                closeCheckService.create(createRequest(PERIOD_JAN, "close-check-it-001"));

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.batchId()).isEqualTo(first.batchId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM close_check_run WHERE request_id = ?",
                Long.class, "close-check-it-001")).isEqualTo(1);

        // 同一期间不带 requestId 可再次检查（每次新运行新快照，工单 14）
        PeriodCloseCheckCreatedResponse third = closeCheckService.create(createRequest(PERIOD_JAN, null));
        assertThat(third.id()).isNotEqualTo(first.id());
        batchWorker.tick();
        awaitBatchTerminal(third.batchId());
        assertThat(closeCheckService.getById(third.id()).status()).isEqualTo("CHECK_PASSED");
        // 两份独立快照并存（重检产生新快照，旧快照不变）
        assertThat(jdbc.queryForObject("SELECT count(*) FROM close_check_snapshot WHERE run_id IN (?, ?)",
                Long.class, first.id(), third.id())).isEqualTo(2);
    }

    // ------------------------------------------------------------- 失败隔离与重跑（工单 14 验收）

    @Test
    void 某类失败不影响其余五类_运行标FAILED_重跑只补未完成类() {
        postingService.post(manualDraft(JAN_DATE));
        // 对照运行：同期间第一次检查正常完成（未复核命中 HAS_EXCEPTIONS）
        long runId = createAndRun(PERIOD_JAN, null);
        assertThat(closeCheckService.getById(runId).status()).isEqualTo("HAS_EXCEPTIONS");

        // 第二次检查：worker 认领前注入单类技术失败——逐项行在 prepare 才由 ON CONFLICT 沿用创建，
        // 故此处预插六行（UNBALANCED_VOUCHERS 的批次项键为非法类型键）：类型解析在检查事务内抛出，
        // 事务回滚（逐项行保持未完成），运行 FAILED 标记由 handler 以独立新事务写入（真实失败路径）
        long runId2 = closeCheckService.create(createRequest(PERIOD_JAN, "close-check-fail-2nd")).id();
        assertThat(runId2).isNotEqualTo(runId);
        jdbc.update("""
                INSERT INTO close_check_item (run_id, check_type, item_key, status)
                VALUES (?, 'UNREVIEWED_VOUCHERS', 'UNREVIEWED_VOUCHERS', 'PENDING'),
                       (?, 'UNBALANCED_VOUCHERS', 'NOT_A_TYPE', 'PENDING'),
                       (?, 'ROLLBACK_PROJECTION_MISMATCH', 'ROLLBACK_PROJECTION_MISMATCH', 'PENDING'),
                       (?, 'GENERATED_ERROR_RECORDS', 'GENERATED_ERROR_RECORDS', 'PENDING'),
                       (?, 'INTERFACE_FAILED_LINES', 'INTERFACE_FAILED_LINES', 'PENDING'),
                       (?, 'UNGENERATED_RECORDS', 'UNGENERATED_RECORDS', 'PENDING')
                """, runId2, runId2, runId2, runId2, runId2, runId2);
        batchWorker.tick();
        long batchId2 = closeCheckService.getById(runId2).batchId();
        awaitBatchTerminal(batchId2);

        PeriodCloseCheckDetailResponse failedRun = closeCheckService.getById(runId2);
        // 其余五类完成；失败类保持未完成（检查事务回滚）；运行标 FAILED（重跑前）
        assertThat(failedRun.status()).isEqualTo("FAILED");
        var items = closeCheckService.getItems(runId2);
        assertThat(items).filteredOn(i -> !i.checkType().equals("UNBALANCED_VOUCHERS"))
                .allSatisfy(i -> assertThat(i.status()).isIn("PASSED", "EXCEPTION"));
        assertThat(itemOf(runId2, "UNBALANCED_VOUCHERS").status()).isEqualTo("PENDING");
        // 失败原因随批次项 result_message 留痕
        assertThat(jdbc.queryForObject(
                "SELECT result_message FROM batch_item WHERE batch_id = ? AND status = 'FAILED'",
                String.class, batchId2)).contains("NOT_A_TYPE");
        // 批次终态 FAILED（存在失败明细）
        assertThat(jdbc.queryForObject(
                "SELECT status FROM batch_job WHERE id = (SELECT batch_id FROM close_check_run WHERE id = ?)",
                String.class, runId2)).isEqualTo("FAILED");

        // 恢复批次项键后重跑：只补未完成类（其余五类终态幂等跳过），运行恢复终态
        jdbc.update("UPDATE close_check_item SET item_key = 'UNBALANCED_VOUCHERS' "
                + "WHERE run_id = ? AND check_type = 'UNBALANCED_VOUCHERS'", runId2);
        long batchId = failedRun.batchId();
        assertThat(batchRuntime.rerun(batchId)).isTrue();
        batchWorker.tick();
        awaitBatchTerminal(batchId);

        PeriodCloseCheckDetailResponse rerunDone = closeCheckService.getById(runId2);
        assertThat(rerunDone.status()).isEqualTo("HAS_EXCEPTIONS");
        assertThat(itemOf(runId2, "UNBALANCED_VOUCHERS").status()).isEqualTo("PASSED");
        // 重跑不重复执行已成功类：其余五类 SUCCEEDED 各一行（处理历史不翻倍）+ 失败类恢复键行补做成功；
        // 原失败键行被 rerun 回置 PENDING 且不再进入重跑键集（selectItemKeys 只补未完成类）
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM batch_item WHERE batch_id = ? AND status = 'SUCCEEDED'",
                Long.class, batchId)).isEqualTo(6);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM batch_item WHERE batch_id = ? AND status = 'PENDING'",
                Long.class, batchId)).isEqualTo(1);
    }

    // ------------------------------------------------------------- 列表口径

    @Test
    void 列表按期间范围与状态筛选_跨度超一月拒绝() {
        long runId = createAndRun(PERIOD_JAN, "close-check-list-1");
        long decRun = createAndRun(PERIOD_DEC, "close-check-list-2");

        PageResponse<com.fmp.accounting.reporting.api.PeriodCloseCheckRow> page =
                closeCheckService.page("2098-12", "2099-01", null, null, null, 1, 20);
        assertThat(page.total()).isEqualTo(2);
        // 发起时间倒序：后发起的在先
        assertThat(page.list().get(0).id()).isEqualTo(decRun);

        assertThat(closeCheckService.page(PERIOD_JAN, PERIOD_JAN, "CHECK_PASSED", null, null, 1, 20).total()).isEqualTo(1);
        assertThat(closeCheckService.page(PERIOD_JAN, PERIOD_JAN, "HAS_EXCEPTIONS", null, null, 1, 20).total()).isZero();

        // 跨度 > 1 个自然月（31 天口径的自然月映射）→ 400
        assertThatThrownBy(() -> closeCheckService.page("2098-11", "2099-01", null, null, null, 1, 20))
                .isInstanceOf(com.fmp.accounting.shared.api.BizException.class)
                .hasMessageContaining("31 天");
        // 颠倒 → 400
        assertThatThrownBy(() -> closeCheckService.page("2099-01", "2098-12", null, null, null, 1, 20))
                .isInstanceOf(com.fmp.accounting.shared.api.BizException.class)
                .hasMessageContaining("颠倒");
        // period 非法 → 400（REPORT_PERIOD_INVALID）
        assertThatThrownBy(() -> closeCheckService.page("2099-13", "2099-13", null, null, null, 1, 20))
                .isInstanceOf(com.fmp.accounting.shared.api.BizException.class);
        // 期间必填：任一端缺失 → 400（与 JobQuerySupport 两端必填口径一致）
        assertThatThrownBy(() -> closeCheckService.page(PERIOD_JAN, null, null, null, null, 1, 20))
                .isInstanceOf(com.fmp.accounting.shared.api.BizException.class);
        assertThatThrownBy(() -> closeCheckService.create(createRequest("2099-1", null)))
                .isInstanceOf(com.fmp.accounting.shared.api.BizException.class)
                .hasMessageContaining("yyyy-MM");
        assertThat(runId).isPositive();
    }

    @Test
    void 列表期间缺失返回400与排序白名单升降序() {
        // 期间必填（B 端第五轮 Q14）：两端缺失 → 400 REPORT_QUERY_PERIOD_REQUIRED（删除缺省当月分支）
        assertThatThrownBy(() -> closeCheckService.page(null, null, null, null, null, 1, 20))
                .isInstanceOf(com.fmp.accounting.shared.api.BizException.class)
                .extracting(e -> ((com.fmp.accounting.shared.api.BizException) e).getCode())
                .isEqualTo("REPORT_QUERY_PERIOD_REQUIRED");

        long runA = createAndRun(PERIOD_DEC, "close-check-sort-1");
        long runB = createAndRun(PERIOD_JAN, "close-check-sort-2");

        // period 升序：DEC 在前；降序：JAN 在前（period 编码序与发起时间序刻意错开）
        assertThat(closeCheckService.page(PERIOD_DEC, PERIOD_JAN, null, "period", "asc", 1, 20)
                .list().stream().map(com.fmp.accounting.reporting.api.PeriodCloseCheckRow::period).toList())
                .containsExactly(PERIOD_DEC, PERIOD_JAN);
        assertThat(closeCheckService.page(PERIOD_DEC, PERIOD_JAN, null, "period", "desc", 1, 20)
                .list().stream().map(com.fmp.accounting.reporting.api.PeriodCloseCheckRow::period).toList())
                .containsExactly(PERIOD_JAN, PERIOD_DEC);

        // createdAt 升/降序（runB 后发起：升序在末尾、降序在最前）
        assertThat(closeCheckService.page(PERIOD_DEC, PERIOD_JAN, null, "createdAt", "asc", 1, 20)
                .list().stream().map(com.fmp.accounting.reporting.api.PeriodCloseCheckRow::id).toList())
                .endsWith(runB);
        assertThat(closeCheckService.page(PERIOD_DEC, PERIOD_JAN, null, "createdAt", "desc", 1, 20)
                .list().stream().map(com.fmp.accounting.reporting.api.PeriodCloseCheckRow::id).toList())
                .startsWith(runB);

        // 全空 = 默认发起时间倒序（后发起的在先）
        assertThat(closeCheckService.page(PERIOD_DEC, PERIOD_JAN, null, null, null, 1, 20)
                .list().stream().map(com.fmp.accounting.reporting.api.PeriodCloseCheckRow::id).toList())
                .startsWith(runB);
    }

    // ------------------------------------------------------------- 夹具

    /** 期间内目标记录数（与关账检查候选口径一致：accounting_date 落在 2099-01）。 */
    private long countTargetRecordsInPeriod() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM target_record "
                        + "WHERE accounting_date BETWEEN DATE '2099-01-01' AND DATE '2099-01-31'",
                Long.class);
    }

    /** 期间内 NEW 目标记录数（UNGENERATED_RECORDS 提示项的候选口径）。 */
    private long countNewTargetRecordsInPeriod() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM target_record "
                        + "WHERE accounting_date BETWEEN DATE '2099-01-01' AND DATE '2099-01-31' "
                        + "AND accounting_status = 'NEW'",
                Long.class);
    }

    /** 发起检查并同步驱动 worker 到终态，返回运行 ID。 */
    private long createAndRun(String period, String requestId) {
        PeriodCloseCheckCreatedResponse created = closeCheckService.create(createRequest(period, requestId));
        batchWorker.tick();
        awaitBatchTerminal(created.batchId());
        return created.id();
    }

    /**
     * 等待批次到达终态：后台 @Scheduled worker 与 tick 均可能认领处理（上下文真实并发），
     * 断言前以终态轮询收敛，避免「tick 未认领到、后台尚未完成」的竞态。
     */
    private void awaitBatchTerminal(long batchId) {
        for (int i = 0; i < 200; i++) {
            String status = jdbc.queryForObject("SELECT status FROM batch_job WHERE id = ?", String.class, batchId);
            if ("SUCCEEDED".equals(status) || "FAILED".equals(status) || "INTERRUPTED".equals(status)) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待批次终态被中断", e);
            }
        }
        throw new IllegalStateException("批次未在时限内到达终态：" + batchId);
    }

    private PeriodCloseCheckCreateRequest createRequest(String period, String requestId) {
        return new PeriodCloseCheckCreateRequest(period, requestId, "it-close-check");
    }

    private PeriodCloseCheckItemResponse itemOf(long runId, String checkType) {
        return closeCheckService.getItems(runId).stream()
                .filter(i -> i.checkType().equals(checkType)).findFirst().orElseThrow();
    }

    /** 种目标记录（指定 accounting_status 与会计日期，来源挂夹具接口行）。 */
    private void seedTargetRecord(String accountingStatus, LocalDate accountingDate, String remark) {
        String bizNo = "CC-" + uuid();
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version,
                                           source_payload_hash, remark)
                VALUES ('PAY_ORDER', ?, ?, ?,
                        (SELECT min(id) FROM interface_line), ?, 1, ?, ?)
                """, bizNo, accountingDate, accountingStatus, "PAYMENT|PAY_ORDER|" + bizNo,
                "hash-" + uuid(), remark);
    }

    /** 种接口行（指定状态与接收时间——归期口径用例的注入点）。 */
    private void seedInterfaceLine(String status, String receivedAt) {
        String idemKey = "CC-LINE-" + uuid();
        jdbc.update("""
                INSERT INTO ingest_request (source_system, interface_code, idempotency_key,
                                            payload_hash, payload, status, received_at)
                VALUES ('it-close-check', 'PAY_ORDER', ?, 'cc-hash', '{}'::jsonb, ?, ?::timestamptz)
                """, idemKey, status, receivedAt);
        long requestId = jdbc.queryForObject(
                "SELECT id FROM ingest_request WHERE idempotency_key = ?", Long.class, idemKey);
        jdbc.update("""
                INSERT INTO interface_header (request_id, interface_code, source_system, header_values,
                                              status, received_at)
                VALUES (?, 'PAY_ORDER', 'it-close-check', '{}'::jsonb, ?, ?::timestamptz)
                """, requestId, status, receivedAt);
        long headerId = jdbc.queryForObject(
                "SELECT id FROM interface_header WHERE request_id = ?", Long.class, requestId);
        jdbc.update("""
                INSERT INTO interface_line (header_id, interface_code, line_no, biz_no, source_record_key,
                                            line_payload, status, error_message, received_at)
                VALUES (?, 'PAY_ORDER', 1, ?, ?, '{}'::jsonb, ?, ?, ?::timestamptz)
                """, headerId, "CC-" + uuid(), "CC|PAY_ORDER|" + idemKey, status, "测试错误", receivedAt);
    }
}
