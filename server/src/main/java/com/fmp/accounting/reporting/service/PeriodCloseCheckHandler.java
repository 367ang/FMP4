package com.fmp.accounting.reporting.service;

import com.fmp.accounting.reporting.domain.CloseCheckType;
import com.fmp.accounting.reporting.infra.CloseCheckMapper;
import com.fmp.accounting.reporting.infra.CloseCheckRunRow;
import com.fmp.accounting.reporting.infra.CloseCheckStatsRow;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.batch.BatchContext;
import com.fmp.accounting.shared.batch.BatchHandler;
import com.fmp.accounting.shared.batch.BatchItemResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 关账检查批次处理器（BatchHandler SPI 实现，工单 14；ADR-0007 / 概要设计 §8.1）。
 *
 * <p>job 模块 worker 认领批次后回调本处理器：
 * <ul>
 *   <li>{@code validateParams}：period 须为 yyyy-MM 合法自然月，否则 400
 *       {@code REPORT_PERIOD_INVALID}（批次创建入口建批前调用——坏参数在提交时被拒绝）；</li>
 *   <li>{@code prepare}：写<b>不可变检查快照</b>（该期间检查输入摘要：期间边界、凭证数、
 *       手工凭证数、目标记录数、接口行数，落 {@code close_check_snapshot}，写入后 UPDATE/DELETE
 *       由数据库触发器拒绝）+ 逐项/逐类行初始化，run PENDING → RUNNING（重跑 FAILED → RUNNING），
 *       全部幂等——扩展行已存在即沿用；run 状态 CAS 0 行即中止批次（INTERRUPTED 可重跑）；</li>
 *   <li>{@code selectItemKeys}：六类检查类型键（重跑只返回未完成类）；</li>
 *   <li>{@code processItem}：逐类执行（{@link CloseCheckExecutor}，每类一个事务）；
 *       执行异常时在<b>独立新事务</b>把 run 置 FAILED（失败隔离——技术失败发生在 aborted
 *       检查事务内不可再写库），逐项行保持未完成、重跑补做。</li>
 * </ul>
 *
 * <p>{@code reporting} 不读 {@code batch_job}：批次状态/统计由前端经 job 的
 * {@code /api/v1/batch-jobs/{id}} 组合（batch_job 唯一来源，ADR-0007）。
 */
@Service
public class PeriodCloseCheckHandler implements BatchHandler {

    private static final Logger log = LoggerFactory.getLogger(PeriodCloseCheckHandler.class);

    /** period 格式：yyyy-MM 合法自然月。 */
    private static final Pattern PERIOD_PATTERN = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");

    /** result_message 截断保护（batch_item.result_message 列宽 1024，留余量）。 */
    private static final int MESSAGE_MAX = 1000;

    private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

    private final CloseCheckMapper closeCheckMapper;
    private final CloseCheckExecutor closeCheckExecutor;

    public PeriodCloseCheckHandler(CloseCheckMapper closeCheckMapper, CloseCheckExecutor closeCheckExecutor) {
        this.closeCheckMapper = closeCheckMapper;
        this.closeCheckExecutor = closeCheckExecutor;
    }

    @Override
    public String jobType() {
        return PeriodCloseCheckService.JOB_TYPE;
    }

    /** 批次参数校验（建批入口调用）：period 缺失或非 yyyy-MM 合法自然月 → 400 REPORT_PERIOD_INVALID。 */
    @Override
    public void validateParams(String params) {
        if (parseValidPeriod(params) == null) {
            throw BizException.badRequest("REPORT_PERIOD_INVALID",
                    "period 须为 yyyy-MM 格式的合法自然月");
        }
    }

    /**
     * 批次准备：写不可变检查快照（输入摘要一次写入，重跑沿用首份）+ 六类逐项/逐类行
     * （幂等：唯一键 ON CONFLICT 兜底），run PENDING → RUNNING（重跑 FAILED → RUNNING 恢复执行中）。
     * run 状态 CAS 0 行即中止（异常 → 批次 INTERRUPTED，可重跑）。
     * 运行行不存在（绕过创建端点直接建批）→ 未预期异常，批次 INTERRUPTED 留痕可查。
     */
    @Override
    public void prepare(BatchContext context, String params) {
        CloseCheckRunRow run = requireRun(context.batchId());
        String period = parseValidPeriod(params);
        if (period == null) {
            // validateParams 已在建批入口拦截；此处空安全防御（直连批次创建的残余风险）
            throw new IllegalStateException("批次参数 period 缺失或非法（prepare，batchId=" + context.batchId() + "）");
        }

        // 不可变检查快照：重跑沿用首份（ADR-0007 快照不可变，重新检查产生新运行新快照）
        closeCheckMapper.insertSnapshot(run.getId(), buildSnapshotContent(period));

        // 六类逐项/逐类行初始化（幂等，重跑不重置已完成项）
        for (CloseCheckType type : CloseCheckType.values()) {
            closeCheckMapper.insertItem(run.getId(), type.name(), type.itemKey());
            closeCheckMapper.insertSummary(run.getId(), type.name());
        }

        // run 置执行中：首次 PENDING → RUNNING；重跑 FAILED → RUNNING（恢复执行，重做未完成类）；
        // 已 RUNNING（worker 崩溃残留重跑）沿用不重复置状态。CAS 0 行即停止（红线 5），批次中止可重跑
        String fromStatus = "PENDING".equals(run.getStatus()) ? "PENDING"
                : "FAILED".equals(run.getStatus()) ? "FAILED" : null;
        if (fromStatus != null) {
            int moved = closeCheckMapper.casRunStatus(run.getId(), fromStatus, "RUNNING",
                    OffsetDateTime.now(), null, run.getRowVersion());
            if (moved == 0) {
                throw new IllegalStateException(
                        "关账检查运行状态版本失配（并发处理），批次中止可重跑（batchId=" + context.batchId() + "）");
            }
        }
    }

    /** 选数：六类检查类型键（确定性顺序 = 枚举声明序）；重跑只返回未完成类（PENDING/RUNNING）。 */
    @Override
    public List<String> selectItemKeys(long batchId, String params) {
        CloseCheckRunRow run = requireRun(batchId);
        return closeCheckMapper.selectUnfinishedItemKeys(run.getId());
    }

    /**
     * 逐类处理（每类一个事务，可重试——重复执行不产生重复业务事实）：委托 {@link CloseCheckExecutor}。
     * 执行异常（含类型键非法、检查 SQL 失败）在检查事务回滚后由 {@link CloseCheckExecutor#markExecutionFailed}
     * 以独立新事务把 run 置 FAILED（aborted 事务内不可再写库），其余五类不受影响；失败原因进
     * batch_item.result_message（本方法返回 fail），重跑只补未完成类。
     */
    @Override
    public BatchItemResult processItem(long batchId, String itemKey, String params) {
        CloseCheckRunRow run = requireRun(batchId);
        try {
            return closeCheckExecutor.execute(run, itemKey);
        } catch (Exception e) {
            log.error("关账检查类执行失败，运行标 FAILED, batchId={}, itemKey={}", batchId, itemKey, e);
            closeCheckExecutor.markExecutionFailed(run);
            return BatchItemResult.fail(truncate("检查执行失败：" + itemKey + "：" + e.getMessage()));
        }
    }

    /** 按 batchId 定位运行行（创建事务 1:1 写入，理论必存在；不存在即配置错误，留痕可查）。 */
    private CloseCheckRunRow requireRun(long batchId) {
        return closeCheckMapper.selectRunByBatchId(batchId)
                .orElseThrow(() -> new IllegalStateException(
                        "关账检查运行行不存在（batchId=" + batchId + "），须经创建端点发起"));
    }

    /** 解析批次参数 period（JSON {"period":"yyyy-MM"}；解析失败返回 null 交由校验拒绝）。 */
    private String parsePeriod(String params) {
        if (params == null || params.isBlank()) {
            return null;
        }
        try {
            JsonNode node = JSON_MAPPER.readTree(params);
            String period = node.path("period").asText(null);
            return period == null || period.isBlank() ? null : period.trim();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 解析并校验批次参数 period（validateParams 与 prepare 共用同一校验口径）：
     * 缺失、解析失败或非 yyyy-MM 合法自然月返回 null。
     */
    private String parseValidPeriod(String params) {
        String period = parsePeriod(params);
        return period != null && PERIOD_PATTERN.matcher(period).matches() ? period : null;
    }

    /**
     * 构建检查快照内容（不可变输入摘要）：期间与边界 + 该期间凭证数/手工凭证数/
     * 目标记录数/接口行数——归期口径与六类检查一致（凭证按 accounting_month、
     * 目标记录按 accounting_date、接口行按 received_at）。
     */
    private String buildSnapshotContent(String period) {
        YearMonth month = YearMonth.parse(period);
        String monthKey = period.replace("-", "");
        CloseCheckStatsRow stats = closeCheckMapper.selectPeriodStats(monthKey, month.atDay(1), month.atEndOfMonth());
        ObjectNode content = JSON_MAPPER.createObjectNode();
        content.put("period", period);
        content.put("periodStart", month.atDay(1).toString());
        content.put("periodEnd", month.atEndOfMonth().toString());
        content.put("voucherCount", stats.getVoucherCount());
        content.put("manualVoucherCount", stats.getManualVoucherCount());
        content.put("targetRecordCount", stats.getTargetRecordCount());
        content.put("interfaceLineCount", stats.getInterfaceLineCount());
        return content.toString();
    }

    private static String truncate(String message) {
        return message.length() <= MESSAGE_MAX ? message : message.substring(0, MESSAGE_MAX);
    }
}
