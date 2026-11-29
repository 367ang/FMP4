package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.domain.AccountingBatch;
import com.fmp.accounting.accounting.domain.BatchParams;
import com.fmp.accounting.accounting.domain.ReversalAttributes;
import com.fmp.accounting.accounting.infra.AccountingBatchMapper;
import com.fmp.accounting.accounting.infra.ReleaseSnapshotMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.batch.BatchContext;
import com.fmp.accounting.shared.batch.BatchHandler;
import com.fmp.accounting.shared.batch.BatchItemResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/**
 * 执行批业务处理器（BatchHandler SPI 实现，P4-06；概要设计 §8.1）。
 *
 * <p>job 模块 worker 认领批次后回调本处理器：prepare 以批次创建时刻为基准解析相对日期窗口
 * 并固定版本（工单 11 / ADR-0009：窗口批按 {@code BatchContext.createdAt()} 换算绝对日期、
 * release_id = 该事件当时最新的冻结版本，在 worker 首次认领时写入 {@code accounting_batch}
 * 固化；重跑检测到扩展行已存在即沿用，版本与日期不变，红线 4）、选数经
 * {@link EventSelectionService}（冻结快照 + NEW + 日期范围 + keyset）、
 * 逐条经 {@link ReversalProcessor}（冲销路径，按事件快照 reverseBaseOriginal 判定）
 * 或 {@link ForwardProcessor}（正向路径：分类匹配/分录取值/落账）。
 *
 * <p>幂等三防线（§6.5/§8.2）：目标记录 NEW+row_version CAS、有效红冲唯一
 * （uk_voucher_reversal_active）、projection_ledger 唯一——中断重跑不重复入账。
 */
@Service
public class AccountingBatchHandler implements BatchHandler {

    private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

    private final EventSelectionService eventSelectionService;
    private final ReversalProcessor reversalProcessor;
    private final ForwardProcessor forwardProcessor;
    private final ReleaseSnapshotMapper releaseSnapshotMapper;
    private final AccountingBatchMapper accountingBatchMapper;

    public AccountingBatchHandler(EventSelectionService eventSelectionService,
                                  ReversalProcessor reversalProcessor,
                                  ForwardProcessor forwardProcessor,
                                  ReleaseSnapshotMapper releaseSnapshotMapper,
                                  AccountingBatchMapper accountingBatchMapper) {
        this.eventSelectionService = eventSelectionService;
        this.reversalProcessor = reversalProcessor;
        this.forwardProcessor = forwardProcessor;
        this.releaseSnapshotMapper = releaseSnapshotMapper;
        this.accountingBatchMapper = accountingBatchMapper;
    }

    @Override
    public String jobType() {
        return AccountingBatchService.JOB_TYPE;
    }

    /**
     * 批次参数校验（工单 11，配置入口在建批前调用）：窗口值非法 / eventId 缺失 /
     * 窗口与绝对日期同时给出 / 非窗口批缺版本或日期 → 400（ACC_BATCH_PARAMS_INVALID），
     * 坏参数在配置时即被拒绝，而不是半夜计划运行才失败。
     */
    @Override
    public void validateParams(String params) {
        if (params == null || params.isBlank()) {
            throw BizException.badRequest("ACC_BATCH_PARAMS_INVALID",
                    "账务生成批参数不能为空（至少需要 eventId）");
        }
        BatchParams p;
        try {
            p = BatchParams.fromJson(params);
        } catch (Exception e) {
            throw BizException.badRequest("ACC_BATCH_PARAMS_INVALID",
                    "账务生成批参数解析失败：" + e.getMessage());
        }
        if (p.eventId() == null) {
            throw BizException.badRequest("ACC_BATCH_PARAMS_INVALID", "参数缺少 eventId（会计事件必填）");
        }
        if (p.dateWindow() != null) {
            if (!BatchParams.WINDOW_TODAY.equals(p.dateWindow())
                    && !BatchParams.WINDOW_YESTERDAY.equals(p.dateWindow())) {
                throw BizException.badRequest("ACC_BATCH_PARAMS_INVALID",
                        "dateWindow 仅支持 TODAY / YESTERDAY：" + p.dateWindow());
            }
            if (p.dateFrom() != null || p.dateTo() != null) {
                throw BizException.badRequest("ACC_BATCH_PARAMS_INVALID",
                        "dateWindow 与 dateFrom/dateTo 二选一，不可同时给出");
            }
        } else if (p.releaseId() == null || p.dateFrom() == null || p.dateTo() == null) {
            throw BizException.badRequest("ACC_BATCH_PARAMS_INVALID",
                    "非窗口批须显式给出 releaseId 与 dateFrom/dateTo（绝对日期 + 显式版本）");
        }
    }

    /**
     * 批次准备钩子：手动批（绝对日期 + 显式版本）的扩展行已在创建事务写入，此处空操作；
     * 窗口批（计划任务，ADR-0009）在此写入扩展行并固化——以批次创建时刻
     * （{@code context.createdAt()}，经服务器默认时区换算的日期）解析相对窗口为绝对日期，
     * 并固定该事件当时最新的冻结版本（事件级快照与来源快照各取最新）。此后 selectItemKeys/
     * processItem 只读扩展行上的固化值，重跑沿用同一行 → 版本与日期不变（红线 4）。
     * 事件无冻结版本时抛错，批次以明确错误失败（INTERRUPTED，错误信息可见）。
     */
    @Override
    public void prepare(BatchContext context, String params) {
        BatchParams configured = BatchParams.fromJson(params);
        if (configured.dateWindow() == null) {
            return;
        }
        // 重跑幂等：扩展行已在首次运行固化，沿用（版本与日期不变）
        if (accountingBatchMapper.selectByBatchId(context.batchId()).isPresent()) {
            return;
        }

        // 窗口基准 = 批次创建时刻（服务器默认时区换算的日期），不用运行时 now()：
        // 避免「23:59 建批、00:00 认领」把 TODAY 解析成第二天导致日生成归错期
        LocalDate createdDate = context.createdAt().atZoneSameInstant(ZoneId.systemDefault()).toLocalDate();
        LocalDate windowDate = BatchParams.WINDOW_YESTERDAY.equals(configured.dateWindow())
                ? createdDate.minusDays(1)
                : createdDate;
        Long releaseId = releaseSnapshotMapper.selectLatestReleaseId("accounting_event", configured.eventId());
        if (releaseId == null) {
            throw BizException.notFound("ACC_BATCH_EVENT_NOT_FROZEN",
                    "会计事件无冻结版本，无法生成（eventId=" + configured.eventId() + "）");
        }
        Long sourceReleaseId = resolveLatestSourceReleaseId(releaseId);

        var batch = new AccountingBatch(context.batchId(), AccountingBatchService.JOB_TYPE,
                releaseId, sourceReleaseId, configured.eventId(),
                windowDate, windowDate, "sched-" + context.batchId(), "system", null,
                configured.dateWindow());
        accountingBatchMapper.insert(batch);
    }

    /**
     * 选数：按冻结快照（NEW + 筛选条件 + 日期范围，keyset），返回 target_record_id 列表。
     * 版本与日期一律读 accounting_batch 上已固化的值（不重新解析 params，红线 4）；
     * 选数异常（快照缺失等）抛出由运行循环置批次 INTERRUPTED 可重跑。
     */
    @Override
    public List<String> selectItemKeys(long batchId, String params) {
        BatchParams batchParams = fixedParams(batchId, params);
        return eventSelectionService.select(batchParams).stream()
                .map(String::valueOf)
                .toList();
    }

    /**
     * 逐条处理（单记录独立事务，失败隔离）：冲销路径（事件快照 reverseBaseOriginal 判定）
     * 调统一「复制取反」服务；正向路径分类匹配 → 分录取值 → 校验 → 落库（{@link ForwardProcessor}）。
     */
    @Override
    public BatchItemResult processItem(long batchId, String itemKey, String params) {
        BatchParams batchParams = fixedParams(batchId, params);
        long targetRecordId = Long.parseLong(itemKey);
        if (isReversalEvent(batchParams)) {
            return reversalProcessor.process(batchId, batchParams, targetRecordId);
        }
        return forwardProcessor.process(batchId, batchParams, targetRecordId);
    }

    /**
     * 批次生效参数：扩展行已存在（手动批创建事务写入 / 窗口批 prepare 固化）时以行为准
     * （release_id、来源快照、事件、日期范围，冲销判定仍取 params）；无扩展行时原样解析 params。
     */
    private BatchParams fixedParams(long batchId, String params) {
        BatchParams configured = BatchParams.fromJson(params);
        return accountingBatchMapper.selectByBatchId(batchId)
                .map(row -> new BatchParams(row.releaseId(),
                        row.sourceReleaseId() != null ? row.sourceReleaseId() : configured.sourceReleaseId(),
                        row.accountingEventId(), row.accountingDateFrom(), row.accountingDateTo(),
                        configured.reversal(), row.dateWindow()))
                .orElse(configured);
    }

    /**
     * 解析事件快照 dependency 中的来源引用（eventSource.id），取该来源当时最新的冻结快照
     * （选数筛选条件，红线 4：与事件版本同在批次创建时刻固定）。
     */
    private Long resolveLatestSourceReleaseId(Long eventReleaseId) {
        String dependency = releaseSnapshotMapper.selectDependencyJson(eventReleaseId);
        if (dependency == null || dependency.isBlank()) {
            throw new IllegalStateException("事件快照缺少 dependency，无法定位事件来源（releaseId=" + eventReleaseId + "）");
        }
        try {
            JsonNode source = JSON_MAPPER.readTree(dependency).path("eventSource").path("id");
            if (!source.canConvertToLong()) {
                throw new IllegalStateException("事件快照 dependency 缺少 eventSource.id（releaseId=" + eventReleaseId + "）");
            }
            Long sourceReleaseId = releaseSnapshotMapper.selectLatestReleaseId("event_source", source.asLong());
            if (sourceReleaseId == null) {
                throw BizException.notFound("ACC_BATCH_SOURCE_NOT_FROZEN",
                        "事件来源无冻结版本，无法生成（releaseId=" + eventReleaseId + "）");
            }
            return sourceReleaseId;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("事件快照 dependency 解析失败（releaseId=" + eventReleaseId + "）", e);
        }
    }

    /**
     * 冲销事件判定：按会计事件级快照三属性（reverseBaseOriginal = 是，红线 4 固定版本）；
     * 无事件级快照时保持 NEW 可重跑（过渡创建形态）。
     */
    private boolean isReversalEvent(BatchParams params) {
        String content = releaseSnapshotMapper.selectContentJson(params.releaseId());
        String dependency = releaseSnapshotMapper.selectDependencyJson(params.releaseId());
        return ReversalAttributes.parse(content, dependency) != null;
    }
}
