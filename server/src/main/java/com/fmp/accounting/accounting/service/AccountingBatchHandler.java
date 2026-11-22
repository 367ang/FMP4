package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.domain.BatchParams;
import com.fmp.accounting.accounting.domain.ReversalAttributes;
import com.fmp.accounting.accounting.infra.ReleaseSnapshotMapper;
import com.fmp.accounting.shared.batch.BatchHandler;
import com.fmp.accounting.shared.batch.BatchItemResult;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 执行批业务处理器（BatchHandler SPI 实现，P4-06；概要设计 §8.1）。
 *
 * <p>job 模块 worker 认领批次后回调本处理器：prepare 为空操作（扩展表在创建事务已写，
 * 重跑幂等）、选数经 {@link EventSelectionService}（冻结快照 + NEW + 日期范围 + keyset）、
 * 逐条经 {@link ReversalProcessor}（冲销路径，按事件快照 reverseBaseOriginal 判定）
 * 或 {@link ForwardProcessor}（正向路径：分类匹配/分录取值/落账）。
 *
 * <p>幂等三防线（§6.5/§8.2）：目标记录 NEW+row_version CAS、有效红冲唯一
 * （uk_voucher_reversal_active）、projection_ledger 唯一——中断重跑不重复入账。
 */
@Service
public class AccountingBatchHandler implements BatchHandler {

    private final EventSelectionService eventSelectionService;
    private final ReversalProcessor reversalProcessor;
    private final ForwardProcessor forwardProcessor;
    private final ReleaseSnapshotMapper releaseSnapshotMapper;

    public AccountingBatchHandler(EventSelectionService eventSelectionService,
                                  ReversalProcessor reversalProcessor,
                                  ForwardProcessor forwardProcessor,
                                  ReleaseSnapshotMapper releaseSnapshotMapper) {
        this.eventSelectionService = eventSelectionService;
        this.reversalProcessor = reversalProcessor;
        this.forwardProcessor = forwardProcessor;
        this.releaseSnapshotMapper = releaseSnapshotMapper;
    }

    @Override
    public String jobType() {
        return AccountingBatchService.JOB_TYPE;
    }

    /**
     * 批次准备钩子：扩展表（accounting_batch）已在创建事务写入，重跑无需重复准备。
     */
    @Override
    public void prepare(long batchId, String params) {
        // 空操作（幂等）
    }

    /**
     * 选数：按冻结快照（NEW + 筛选条件 + 日期范围，keyset），返回 target_record_id 列表。
     * 选数异常（快照缺失等）抛出由运行循环置批次 INTERRUPTED 可重跑。
     */
    @Override
    public List<String> selectItemKeys(long batchId, String params) {
        BatchParams batchParams = BatchParams.fromJson(params);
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
        BatchParams batchParams = BatchParams.fromJson(params);
        long targetRecordId = Long.parseLong(itemKey);
        if (isReversalEvent(batchParams)) {
            return reversalProcessor.process(batchId, batchParams, targetRecordId);
        }
        return forwardProcessor.process(batchId, batchParams, targetRecordId);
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
