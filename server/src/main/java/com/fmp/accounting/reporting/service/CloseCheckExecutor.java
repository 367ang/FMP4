package com.fmp.accounting.reporting.service;

import com.fmp.accounting.reporting.domain.CloseCheckType;
import com.fmp.accounting.reporting.infra.CloseCheckLineHitRow;
import com.fmp.accounting.reporting.infra.CloseCheckMapper;
import com.fmp.accounting.reporting.infra.CloseCheckRunRow;
import com.fmp.accounting.reporting.infra.CloseCheckTargetHitRow;
import com.fmp.accounting.reporting.infra.CloseCheckVoucherHitRow;
import com.fmp.accounting.shared.batch.BatchItemResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;

/**
 * 关账检查执行器（工单 14，ADR-0007）：六类检查逐类执行，<b>每类一个事务</b>（失败隔离——
 * 一类失败不影响其余五类；重跑只补未完成类）。
 *
 * <p>单类事务内：item 置 RUNNING（CAS）→ 执行候选计数与命中查询（只读 SQL，reporting 自有
 * Mapper 读 posting/ingestion 事实表）→ upsert 逐类计数 → item 置终态（阻断命中 EXCEPTION /
 * 提示项命中 PASSED + advisory 计数）→ 六类全部完成时写 run 终态（任一阻断异常 →
 * HAS_EXCEPTIONS，否则 CHECK_PASSED——提示项不计入异常、不阻断通过，GLOSSARY「提示项」）。
 *
 * <p>计数口径：exception/advisory 来自独立计数 SQL（准确，不随摘要截断低估——
 * 不得以差异 0 伪装闭环）；命中摘要（前 {@value #HIT_LIMIT} 条）只进 result_message。
 * 检查类执行异常：同事务写 run FAILED（CAS），返回 {@code BatchItemResult.fail}
 * （批次项失败、批次终态 FAILED，重跑幂等补做本类）。
 */
@Service
public class CloseCheckExecutor {

    /** 命中摘要最多列出的条数（完整命中数以计数 SQL 为准）。 */
    private static final int HIT_LIMIT = 5;

    /** result_message 截断保护（列宽 1024，留余量）。 */
    private static final int MESSAGE_MAX = 1000;

    private final CloseCheckMapper closeCheckMapper;

    public CloseCheckExecutor(CloseCheckMapper closeCheckMapper) {
        this.closeCheckMapper = closeCheckMapper;
    }

    /**
     * 单类检查（一个事务）：可重复执行——重复处理同一 check_type 覆写计数与摘要，
     * 不产生重复业务事实（只读检查，天然幂等）。
     *
     * @param run       运行行（含期间与 row_version，供终态 CAS）
     * @param checkType 检查类型键
     */
    @Transactional
    public BatchItemResult execute(CloseCheckRunRow run, String checkType) {
        String month = run.getPeriod().replace("-", "");
        YearMonth yearMonth = YearMonth.parse(run.getPeriod());
        LocalDate dateFrom = yearMonth.atDay(1);
        LocalDate dateTo = yearMonth.atEndOfMonth();

        try {
            CloseCheckType type = CloseCheckType.valueOf(checkType);
            // 逐项置执行中（PENDING → RUNNING；重跑残留 RUNNING 的项直接续做，终态 CAS 兜底）
            closeCheckMapper.casItemStatus(run.getId(), type.name(), "PENDING", "RUNNING", null);

            CheckOutcome outcome = switch (type) {
                case UNREVIEWED_VOUCHERS -> checkUnreviewedVouchers(month);
                case UNBALANCED_VOUCHERS -> checkUnbalancedVouchers(month);
                case ROLLBACK_PROJECTION_MISMATCH -> checkRollbackProjectionMismatch(month);
                case GENERATED_ERROR_RECORDS -> checkGeneratedErrorRecords(dateFrom, dateTo);
                case INTERFACE_FAILED_LINES -> checkInterfaceFailedLines(dateFrom, dateTo);
                case UNGENERATED_RECORDS -> checkUngeneratedRecords(dateFrom, dateTo);
            };

            // 逐类计数（total = 候选对象数；passed = total − exception − advisory）
            closeCheckMapper.upsertSummary(run.getId(), type.name(), outcome.total(),
                    outcome.total() - outcome.exception() - outcome.advisory(),
                    outcome.exception(), outcome.advisory());
            // 逐项终态：阻断命中 EXCEPTION；提示项命中或无命中 PASSED（提示项不计入异常，GLOSSARY「提示项」；
            // 无命中的阻断类同样 PASSED——EXCEPTION 表达「存在异常」而非「该类执行过」）
            String itemStatus = outcome.exception() > 0 || outcome.advisory() > 0
                    ? type.hitItemStatus() : "PASSED";
            closeCheckMapper.casItemStatus(run.getId(), type.name(), "RUNNING", itemStatus,
                    outcome.message());

            // 六类全部完成 → 写 run 终态（同事务，最后一类完成时判定）
            finishRunIfAllDone(run);
            return BatchItemResult.ok(outcome.message());
        } catch (Exception e) {
            // 检查类技术失败：不影响其余五类（各类独立事务）；run 标 FAILED，重跑只补本类
            String reason = "检查执行失败：" + checkType + "：" + e.getMessage();
            closeCheckMapper.casRunStatus(run.getId(), "RUNNING", "FAILED", null,
                    OffsetDateTime.now(), run.getRowVersion());
            return BatchItemResult.fail(truncate(reason));
        }
    }

    /**
     * 六类全部完成时写 run 终态（CAS RUNNING → HAS_EXCEPTIONS / CHECK_PASSED）：
     * 任一类阻断异常 → HAS_EXCEPTIONS（存在未处理异常，期间账务尚未闭环）；
     * 仅提示项命中或全部通过 → CHECK_PASSED（提示项不计入异常、不阻断通过）。
     * CAS 失配（并发完成或已终态）静默——幂等重做不重复判定。
     */
    private void finishRunIfAllDone(CloseCheckRunRow run) {
        if (closeCheckMapper.countUnfinishedItems(run.getId()) > 0) {
            return;
        }
        boolean anyException = closeCheckMapper.selectSummariesByRunId(run.getId()).stream()
                .anyMatch(s -> s.getException() > 0);
        closeCheckMapper.casRunStatus(run.getId(), "RUNNING",
                anyException ? "HAS_EXCEPTIONS" : "CHECK_PASSED",
                null, OffsetDateTime.now(), run.getRowVersion());
    }

    // ------------------------------------------------------------- 六类检查（准确计数 + 命中摘要）

    /** 未复核手工凭证（阻断）：候选 = 期间内手工凭证，命中 = review_status=PENDING。 */
    private CheckOutcome checkUnreviewedVouchers(String month) {
        long total = closeCheckMapper.countManualVouchers(month);
        long exception = closeCheckMapper.countUnreviewedVouchers(month);
        List<CloseCheckVoucherHitRow> hits = closeCheckMapper.selectUnreviewedVouchers(month, HIT_LIMIT);
        String detail = voucherDetail(hits,
                h -> "#" + h.getVoucherId() + " " + h.getVoucherNo() + "（" + h.getSummary() + "）");
        return new CheckOutcome(total, exception, 0, blockedMessage("未复核手工凭证", detail));
    }

    /** 借贷不平凭证（阻断；数据库触发器兜底下正常不出现，出现即 S1，检查保留）：按凭证 × 币种借 ≠ 贷。 */
    private CheckOutcome checkUnbalancedVouchers(String month) {
        long total = closeCheckMapper.countVoucherCurrencyPairs(month);
        long exception = closeCheckMapper.countUnbalancedVouchers(month);
        List<CloseCheckVoucherHitRow> hits = closeCheckMapper.selectUnbalancedVouchers(month, HIT_LIMIT);
        String detail = voucherDetail(hits,
                h -> "#" + h.getVoucherId() + " " + h.getVoucherNo() + "（" + h.getCurrency()
                        + " 借 " + money(h.getDebitAmount()) + " ≠ 贷 " + money(h.getCreditAmount()) + "）");
        return new CheckOutcome(total, exception, 0, blockedMessage("借贷不平凭证", detail));
    }

    /** 回滚投影不一致（阻断）：候选 = 期间内已回滚凭证，命中 = 投影台账无 REVERSE 反向冲减行。 */
    private CheckOutcome checkRollbackProjectionMismatch(String month) {
        long total = closeCheckMapper.countRolledBackVouchers(month);
        long exception = closeCheckMapper.countRollbackProjectionMismatch(month);
        List<CloseCheckVoucherHitRow> hits = closeCheckMapper.selectRollbackProjectionMismatch(month, HIT_LIMIT);
        String detail = voucherDetail(hits,
                h -> "#" + h.getVoucherId() + " " + h.getVoucherNo() + "（" + h.getAccountingDate() + "）");
        return new CheckOutcome(total, exception, 0, blockedMessage("回滚投影不一致", detail));
    }

    /** 生成失败记录（阻断）：候选 = accounting_date 落期目标记录，命中 = GENERATED_ERROR。 */
    private CheckOutcome checkGeneratedErrorRecords(LocalDate dateFrom, LocalDate dateTo) {
        long total = closeCheckMapper.countTargetRecordsInPeriod(dateFrom, dateTo);
        long exception = closeCheckMapper.countGeneratedErrorRecords(dateFrom, dateTo);
        List<CloseCheckTargetHitRow> hits = closeCheckMapper.selectGeneratedErrorRecords(dateFrom, dateTo, HIT_LIMIT);
        String detail = targetDetail(hits,
                h -> "#" + h.getTargetRecordId() + " " + h.getBizNo() + "（" + h.getTargetType() + "）");
        return new CheckOutcome(total, exception, 0, blockedMessage("生成失败记录", detail));
    }

    /** 接口失败行（阻断，按接收月归期 ADR-0007）：候选 = received_at 落期接口行，命中 = REJECTED/SYNC_FAILED。 */
    private CheckOutcome checkInterfaceFailedLines(LocalDate dateFrom, LocalDate dateTo) {
        long total = closeCheckMapper.countInterfaceLinesInPeriod(dateFrom, dateTo);
        long exception = closeCheckMapper.countInterfaceFailedLines(dateFrom, dateTo);
        List<CloseCheckLineHitRow> hits = closeCheckMapper.selectInterfaceFailedLines(dateFrom, dateTo, HIT_LIMIT);
        String detail = hits.stream()
                .map(h -> "#" + h.getLineId() + " " + h.getInterfaceCode() + " " + h.getBizNo()
                        + "（" + h.getStatus() + "）")
                .reduce((a, b) -> a + "；" + b)
                .orElse("");
        return new CheckOutcome(total, exception, 0, blockedMessage("接口失败行", detail));
    }

    /** 未生成记录（提示项）：候选 = accounting_date 落期目标记录，命中 = NEW（月末未生成允许次日补，不阻断通过）。 */
    private CheckOutcome checkUngeneratedRecords(LocalDate dateFrom, LocalDate dateTo) {
        long total = closeCheckMapper.countTargetRecordsInPeriod(dateFrom, dateTo);
        long advisory = closeCheckMapper.countUngeneratedRecords(dateFrom, dateTo);
        List<CloseCheckTargetHitRow> hits = closeCheckMapper.selectUngeneratedRecords(dateFrom, dateTo, HIT_LIMIT);
        String detail = targetDetail(hits,
                h -> "#" + h.getTargetRecordId() + " " + h.getBizNo() + "（" + h.getTargetType() + "）");
        return new CheckOutcome(total, 0, advisory, advisoryMessage(detail));
    }

    // ------------------------------------------------------------- 摘要组装

    private String voucherDetail(List<CloseCheckVoucherHitRow> hits,
                                 java.util.function.Function<CloseCheckVoucherHitRow, String> format) {
        return hits.stream().map(format).reduce((a, b) -> a + "；" + b).orElse("");
    }

    private String targetDetail(List<CloseCheckTargetHitRow> hits,
                                java.util.function.Function<CloseCheckTargetHitRow, String> format) {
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

    private static String truncate(String message) {
        return message.length() <= MESSAGE_MAX ? message : message.substring(0, MESSAGE_MAX);
    }

    /** 单类检查结果：候选总数 / 阻断异常数 / 提示项命中数 / 摘要消息。 */
    private record CheckOutcome(long total, long exception, long advisory, String message) {
    }
}
