package com.fmp.accounting.reporting.service;

import com.fmp.accounting.reporting.domain.CloseCheckType;
import com.fmp.accounting.reporting.infra.CloseCheckItemRow;
import com.fmp.accounting.reporting.infra.CloseCheckLineHitRow;
import com.fmp.accounting.reporting.infra.CloseCheckMapper;
import com.fmp.accounting.reporting.infra.CloseCheckRunRow;
import com.fmp.accounting.reporting.infra.CloseCheckTargetHitRow;
import com.fmp.accounting.reporting.infra.CloseCheckVoucherHitRow;
import com.fmp.accounting.shared.batch.BatchItemResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.function.Function;

/**
 * 关账检查执行器（工单 14，ADR-0007）：六类检查逐类执行，<b>每类一个事务</b>（失败隔离——
 * 一类失败不影响其余五类；重跑只补未完成类）。
 *
 * <p>单类事务内：读取逐项行（CAS 基准版本）→ PENDING 置 RUNNING（CAS）→ 执行候选计数与
 * 命中查询（只读 SQL，reporting 自有 Mapper 读 posting/ingestion 事实表）→ 逐项终态 CAS →
 * upsert 逐类计数 → 六类全部完成时写 run 终态（任一阻断异常 → HAS_EXCEPTIONS，否则
 * CHECK_PASSED——提示项不计入异常、不阻断通过，GLOSSARY「提示项」）。
 *
 * <p>状态迁移全部按红线 5 CAS（前置状态 + row_version），影响行数 0 即停止——
 * 不再写后续状态，返回失败原因（批次项 FAILED 留痕）。检查类执行异常直接传播
 * （事务回滚，逐项行保持未完成、重跑补做）：运行标 FAILED 由
 * {@link #markExecutionFailed} 以<b>独立新事务</b>完成（技术失败发生在 aborted
 * 事务内不可再写库——失败标记与检查事务分离，见 {@code PeriodCloseCheckHandler#processItem}）。
 */
@Service
public class CloseCheckExecutor {

    private static final Logger log = LoggerFactory.getLogger(CloseCheckExecutor.class);

    /** 命中摘要最多列出的条数（完整命中数以计数 SQL 为准）。 */
    private static final int HIT_LIMIT = 5;

    private final CloseCheckMapper closeCheckMapper;

    public CloseCheckExecutor(CloseCheckMapper closeCheckMapper) {
        this.closeCheckMapper = closeCheckMapper;
    }

    /**
     * 单类检查（一个事务）：可重复执行——重复处理同一 check_type 覆写计数与摘要，
     * 不产生重复业务事实（只读检查，天然幂等）。执行异常直接传播（事务回滚），
     * 失败标记由 {@link #markExecutionFailed} 独立事务承接。
     *
     * @param run       运行行（含期间与 row_version，供终态 CAS）
     * @param checkType 检查类型键
     */
    @Transactional
    public BatchItemResult execute(CloseCheckRunRow run, String checkType) {
        CloseCheckType type = CloseCheckType.valueOf(checkType);
        String month = run.getPeriod().replace("-", "");
        YearMonth yearMonth = YearMonth.parse(run.getPeriod());
        LocalDate dateFrom = yearMonth.atDay(1);
        LocalDate dateTo = yearMonth.atEndOfMonth();

        // 逐项行（CAS 基准：状态与 row_version）；缺行即 prepare 未完成，中止本类
        CloseCheckItemRow item = closeCheckMapper.selectItem(run.getId(), type.name())
                .orElseThrow(() -> new IllegalStateException(
                        "检查项行不存在（runId=" + run.getId() + ", checkType=" + type.name() + "），prepare 未完成"));

        long expectedVersion = item.getRowVersion();
        if ("PENDING".equals(item.getStatus())) {
            // PENDING → RUNNING（CAS）；0 行即停止——并发已接管，不再写后续状态
            if (closeCheckMapper.casItemStatus(run.getId(), type.name(), "PENDING", "RUNNING", null, expectedVersion) == 0) {
                return BatchItemResult.fail(versionConflict(type.name()));
            }
            expectedVersion += 1;
        } else if (!"RUNNING".equals(item.getStatus())) {
            // 已终态重入（selectItemKeys 不会返回，防御性幂等跳过）
            return BatchItemResult.ok("检查项已完成，幂等跳过：" + type.name());
        }

        CheckOutcome outcome = switch (type) {
            case UNREVIEWED_VOUCHERS -> checkUnreviewedVouchers(month);
            case UNBALANCED_VOUCHERS -> checkUnbalancedVouchers(month);
            case ROLLBACK_PROJECTION_MISMATCH -> checkRollbackProjectionMismatch(month);
            case GENERATED_ERROR_RECORDS -> checkGeneratedErrorRecords(dateFrom, dateTo);
            case INTERFACE_FAILED_LINES -> checkInterfaceFailedLines(dateFrom, dateTo);
            case UNGENERATED_RECORDS -> checkUngeneratedRecords(dateFrom, dateTo);
        };

        // 逐项终态 CAS（红线 5）：阻断命中 EXCEPTION；提示项命中或无命中 PASSED
        // （提示项不计入异常，GLOSSARY「提示项」；无命中的阻断类同样 PASSED——EXCEPTION 表达
        // 「存在异常」而非「该类执行过」）。0 行即停止，不再写计数与运行终态。
        String itemStatus = outcome.exception() > 0 || outcome.advisory() > 0
                ? type.hitItemStatus() : "PASSED";
        if (closeCheckMapper.casItemStatus(run.getId(), type.name(), "RUNNING", itemStatus,
                outcome.message(), expectedVersion) == 0) {
            return BatchItemResult.fail(versionConflict(type.name()));
        }

        // 逐类计数（total = 候选对象数；passed = total − exception − advisory），终态成功后写入
        closeCheckMapper.upsertSummary(run.getId(), type.name(), outcome.total(),
                outcome.total() - outcome.exception() - outcome.advisory(),
                outcome.exception(), outcome.advisory());

        // 六类全部完成 → 写 run 终态（同事务，最后一类完成时判定）
        finishRunIfAllDone(run);
        return BatchItemResult.ok(outcome.message());
    }

    /**
     * 检查类执行失败的运行标记（<b>独立新事务</b>）：技术失败的检查事务已回滚
     * （逐项行保持未完成、重跑补做；aborted 事务内不可再写库），本事务仅把 run 置 FAILED
     * （CAS RUNNING → FAILED）——失败原因随批次项 result_message 留痕。
     * CAS 0 行为并发终态已写的幂等失配，记录日志不视为故障。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markExecutionFailed(CloseCheckRunRow run) {
        int moved = closeCheckMapper.casRunStatus(run.getId(), "RUNNING", "FAILED", null,
                OffsetDateTime.now(), run.getRowVersion());
        if (moved == 0) {
            log.warn("运行 FAILED 标记 CAS 失配（并发终态已写），跳过 runId={}", run.getId());
        }
    }

    /**
     * 六类全部完成时写 run 终态（CAS RUNNING → HAS_EXCEPTIONS / CHECK_PASSED）：
     * 任一类阻断异常 → HAS_EXCEPTIONS（存在未处理异常，期间账务尚未闭环）；
     * 仅提示项命中或全部通过 → CHECK_PASSED（提示项不计入异常、不阻断通过）。
     * CAS 0 行为并发终态已写的幂等失配——记录日志，不再覆写。
     */
    private void finishRunIfAllDone(CloseCheckRunRow run) {
        if (closeCheckMapper.countUnfinishedItems(run.getId()) > 0) {
            return;
        }
        boolean anyException = closeCheckMapper.selectSummariesByRunId(run.getId()).stream()
                .anyMatch(s -> s.getException() > 0);
        int moved = closeCheckMapper.casRunStatus(run.getId(), "RUNNING",
                anyException ? "HAS_EXCEPTIONS" : "CHECK_PASSED",
                null, OffsetDateTime.now(), run.getRowVersion());
        if (moved == 0) {
            log.warn("运行终态 CAS 失配（并发终态已写），跳过 runId={}", run.getId());
        }
    }

    private static String versionConflict(String checkType) {
        return "检查项状态版本失配（并发处理或状态已前进），停止本类处理：" + checkType;
    }

    // ------------------------------------------------------------- 六类检查（准确计数 + 命中摘要）

    /** 未复核手工凭证（阻断）：候选 = 期间内手工凭证，命中 = review_status=PENDING。 */
    private CheckOutcome checkUnreviewedVouchers(String month) {
        long total = closeCheckMapper.countManualVouchers(month);
        long exception = closeCheckMapper.countUnreviewedVouchers(month);
        List<CloseCheckVoucherHitRow> hits = closeCheckMapper.selectUnreviewedVouchers(month, HIT_LIMIT);
        String detail = joinDetail(hits,
                h -> "#" + h.getVoucherId() + " " + h.getVoucherNo() + "（" + h.getSummary() + "）");
        return new CheckOutcome(total, exception, 0, blockedMessage("未复核手工凭证", detail));
    }

    /** 借贷不平凭证（阻断；数据库触发器兜底下正常不出现，出现即 S1，检查保留）：按凭证 × 币种借 ≠ 贷。 */
    private CheckOutcome checkUnbalancedVouchers(String month) {
        long total = closeCheckMapper.countVoucherCurrencyPairs(month);
        long exception = closeCheckMapper.countUnbalancedVouchers(month);
        List<CloseCheckVoucherHitRow> hits = closeCheckMapper.selectUnbalancedVouchers(month, HIT_LIMIT);
        String detail = joinDetail(hits,
                h -> "#" + h.getVoucherId() + " " + h.getVoucherNo() + "（" + h.getCurrency()
                        + " 借 " + money(h.getDebitAmount()) + " ≠ 贷 " + money(h.getCreditAmount()) + "）");
        return new CheckOutcome(total, exception, 0, blockedMessage("借贷不平凭证", detail));
    }

    /** 回滚投影不一致（阻断）：候选 = 期间内已回滚凭证，命中 = 投影台账无 REVERSE 反向冲减行。 */
    private CheckOutcome checkRollbackProjectionMismatch(String month) {
        long total = closeCheckMapper.countRolledBackVouchers(month);
        long exception = closeCheckMapper.countRollbackProjectionMismatch(month);
        List<CloseCheckVoucherHitRow> hits = closeCheckMapper.selectRollbackProjectionMismatch(month, HIT_LIMIT);
        String detail = joinDetail(hits,
                h -> "#" + h.getVoucherId() + " " + h.getVoucherNo() + "（" + h.getAccountingDate() + "）");
        return new CheckOutcome(total, exception, 0, blockedMessage("回滚投影不一致", detail));
    }

    /** 生成失败记录（阻断）：候选 = accounting_date 落期目标记录，命中 = GENERATED_ERROR。 */
    private CheckOutcome checkGeneratedErrorRecords(LocalDate dateFrom, LocalDate dateTo) {
        long total = closeCheckMapper.countTargetRecordsInPeriod(dateFrom, dateTo);
        long exception = closeCheckMapper.countGeneratedErrorRecords(dateFrom, dateTo);
        List<CloseCheckTargetHitRow> hits = closeCheckMapper.selectGeneratedErrorRecords(dateFrom, dateTo, HIT_LIMIT);
        String detail = joinDetail(hits,
                h -> "#" + h.getTargetRecordId() + " " + h.getBizNo() + "（" + h.getTargetType() + "）");
        return new CheckOutcome(total, exception, 0, blockedMessage("生成失败记录", detail));
    }

    /** 接口失败行（阻断，按接收月归期 ADR-0007）：候选 = received_at 落期接口行，命中 = REJECTED/SYNC_FAILED。 */
    private CheckOutcome checkInterfaceFailedLines(LocalDate dateFrom, LocalDate dateTo) {
        long total = closeCheckMapper.countInterfaceLinesInPeriod(dateFrom, dateTo);
        long exception = closeCheckMapper.countInterfaceFailedLines(dateFrom, dateTo);
        List<CloseCheckLineHitRow> hits = closeCheckMapper.selectInterfaceFailedLines(dateFrom, dateTo, HIT_LIMIT);
        String detail = joinDetail(hits,
                h -> "#" + h.getLineId() + " " + h.getInterfaceCode() + " " + h.getBizNo()
                        + "（" + h.getStatus() + "）");
        return new CheckOutcome(total, exception, 0, blockedMessage("接口失败行", detail));
    }

    /** 未生成记录（提示项）：候选 = accounting_date 落期目标记录，命中 = NEW（月末未生成允许次日补，不阻断通过）。 */
    private CheckOutcome checkUngeneratedRecords(LocalDate dateFrom, LocalDate dateTo) {
        long total = closeCheckMapper.countTargetRecordsInPeriod(dateFrom, dateTo);
        long advisory = closeCheckMapper.countUngeneratedRecords(dateFrom, dateTo);
        List<CloseCheckTargetHitRow> hits = closeCheckMapper.selectUngeneratedRecords(dateFrom, dateTo, HIT_LIMIT);
        String detail = joinDetail(hits,
                h -> "#" + h.getTargetRecordId() + " " + h.getBizNo() + "（" + h.getTargetType() + "）");
        return new CheckOutcome(total, 0, advisory, advisoryMessage(detail));
    }

    // ------------------------------------------------------------- 摘要组装

    /** 命中明细拼接（前 N 条由查询 LIMIT 保证）：行格式化后以「；」连接，无命中返回空串。 */
    private <T> String joinDetail(List<T> hits, Function<T, String> format) {
        return hits.stream().map(format).reduce((a, b) -> a + "；" + b).orElse("");
    }

    /** 阻断类摘要：命中明细（前 N 条）+ 重新检查提示；未命中输出「未发现」。 */
    private String blockedMessage(String label, String detail) {
        if (detail.isEmpty()) {
            return "未发现" + label;
        }
        return "命中" + label + "：" + detail + "（异常清单仅列前 " + HIT_LIMIT + " 条，全部处理后须重新检查）";
    }

    /** 提示项摘要：命中明细（前 N 条）+ 中性提示；未命中输出「未发现」。 */
    private String advisoryMessage(String detail) {
        if (detail.isEmpty()) {
            return "未发现未生成记录";
        }
        return "提示（不阻断）：" + detail + "（提示项仅列前 " + HIT_LIMIT + " 条；月末未生成允许次日补）";
    }

    private static String money(BigDecimal amount) {
        return amount == null ? "0" : amount.toPlainString();
    }

    /** 单类检查结果：候选总数 / 阻断异常数 / 提示项命中数 / 摘要消息。 */
    private record CheckOutcome(long total, long exception, long advisory, String message) {
    }
}
