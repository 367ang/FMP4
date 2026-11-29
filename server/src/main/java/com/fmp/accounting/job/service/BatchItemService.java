package com.fmp.accounting.job.service;

import com.fmp.accounting.job.domain.BatchItem;
import com.fmp.accounting.job.domain.BatchItemStatus;
import com.fmp.accounting.job.infra.BatchItemMapper;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 批次明细处理。幂等依据：同批次内 item_key 唯一 + 状态 CAS。
 * 重跑时已非 PENDING 的项不会被覆盖；同 key 重复提交由唯一约束兜底返回 0。
 */
@Service
public class BatchItemService {

    private final BatchItemMapper itemMapper;

    public BatchItemService(BatchItemMapper itemMapper) {
        this.itemMapper = itemMapper;
    }

    /**
     * 声明一条待处理明细，返回需要处理的项；不需要处理（已终态）时返回 null。
     *
     * <p>幂等语义（重跑安全）：
     * <ul>
     *   <li>同 key 不存在 → 插入 PENDING 并返回，调用方执行业务逻辑；</li>
     *   <li>同 key 已是 PENDING（上次中断遗留）→ 返回它，调用方补做；</li>
     *   <li>同 key 已终态（SUCCEEDED/FAILED/SKIPPED）→ 返回 null，调用方跳过，不重复执行。</li>
     * </ul>
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public BatchItem declareIfAbsent(long batchId, String itemKey) {
        BatchItem item = new BatchItem();
        item.setBatchId(batchId);
        item.setItemKey(itemKey);
        item.setStatus(BatchItemStatus.PENDING);
        int rows = itemMapper.insertIfAbsent(item);
        if (rows == 1) {
            return item;
        }
        BatchItem existing = itemMapper.selectByBatchIdAndKey(batchId, itemKey);
        return (existing != null && existing.getStatus() == BatchItemStatus.PENDING) ? existing : null;
    }

    /**
     * 明细置终态。仅 PENDING 可迁移；已终态（含重跑后 SKIPPED）不会被覆盖。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public boolean finish(long itemId, int expectedVersion, BatchItemStatus target, String resultMessage) {
        int rows = itemMapper.finishWithCas(itemId, expectedVersion, target.name(), resultMessage);
        return rows == 1;
    }

    public List<BatchItem> listByBatch(long batchId) {
        return itemMapper.selectByBatchId(batchId);
    }

    public List<BatchItem> listPendingByBatch(long batchId) {
        return itemMapper.selectPendingByBatchId(batchId);
    }

    /**
     * 按 batch_id 分组的四态计数（工单 09）：SQL 聚合（GROUP BY batch_id, status）一次查出，
     * 批次列表与详情统计不读全量明细。无明细的批次计数为全 0。
     */
    public Map<Long, Map<BatchItemStatus, Integer>> countByBatchIds(List<Long> batchIds) {
        if (batchIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Map<BatchItemStatus, Integer>> result = new HashMap<>();
        for (Map<String, Object> row : itemMapper.countByBatchIds(batchIds)) {
            long batchId = ((Number) row.get("batch_id")).longValue();
            BatchItemStatus status = BatchItemStatus.valueOf((String) row.get("status"));
            int count = ((Number) row.get("cnt")).intValue();
            result.computeIfAbsent(batchId, k -> new EnumMap<>(BatchItemStatus.class))
                    .merge(status, count, Integer::sum);
        }
        return result;
    }

    /** 单批次四态计数（{@link #countByBatchIds} 的单批次便捷形式）。 */
    public Map<BatchItemStatus, Integer> countByBatch(long batchId) {
        return countByBatchIds(List.of(batchId))
                .getOrDefault(batchId, new EnumMap<>(BatchItemStatus.class));
    }

    /**
     * 重跑回置（工单 09）：把该批次全部 FAILED 明细置回 PENDING，仅当批次同事务内已成功
     * 重置为 PENDING 后由 {@link BatchJobService#rerun} 调用——失败项已是终态，
     * 不回置则 worker 的幂等声明会跳过它们，重跑无法补做。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public int resetFailedToPending(long batchId) {
        return itemMapper.resetFailedToPending(batchId);
    }

    /**
     * 逐条明细分页（工单 09b，批次详情抽屉）：可选 status 过滤、updated_at 倒序，
     * 分页参数经 {@link JobQuerySupport} 钳制，不读全量明细。
     */
    @Transactional(readOnly = true)
    public PageResponse<BatchItem> pageByBatch(long batchId, BatchItemStatus status, int page, int pageSize) {
        PageRequest pageRequest = JobQuerySupport.clampPage(page, pageSize);
        String statusName = status == null ? null : status.name();
        long total = itemMapper.countByBatchId(batchId, statusName);
        List<BatchItem> list = itemMapper.selectPageByBatchId(batchId, statusName,
                pageRequest.getPageSize(), pageRequest.offset());
        return PageResponse.of(total, pageRequest, list);
    }
}
