package com.fmp.accounting.job.service;

import com.fmp.accounting.job.domain.BatchItem;
import com.fmp.accounting.job.domain.BatchItemStatus;
import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.domain.JobRun;
import com.fmp.accounting.job.infra.JobRunMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 批次运行时门面（概要设计 §8.1：launch/status/rerun 由 job 实现）。
 * 供业务模块发起与查询批次：launch 薄封装 createBatch（调度器只创建批次，不直接执行业务）；
 * status 聚合批次状态、item 统计与最近一次运行记录；rerun 封装重跑（仅 INTERRUPTED 可重置，
 * 重跑不重建明细，靠 item_key 幂等跳过已处理项）。
 *
 * <p>实现 shared 批处理 SPI 的 {@link com.fmp.accounting.shared.batch.BatchLauncher}：
 * 业务模块（accounting 等）经 shared 接口注入本门面发起批次（P4-06），编译依赖不指向 job。
 */
@Service
public class BatchRuntime implements com.fmp.accounting.shared.batch.BatchLauncher {

    private final BatchJobService batchJobService;
    private final BatchItemService batchItemService;
    private final JobRunMapper runMapper;

    public BatchRuntime(BatchJobService batchJobService,
                        BatchItemService batchItemService,
                        JobRunMapper runMapper) {
        this.batchJobService = batchJobService;
        this.batchItemService = batchItemService;
        this.runMapper = runMapper;
    }

    /**
     * 发起批次（202 语义由调用方 API 层承载）：只创建 PENDING 批次，执行由 worker 认领。
     *
     * @return batchId（batch_job 主键）
     */
    @Override
    @Transactional
    public long launch(String jobType, String params, Long scheduledJobId) {
        return batchJobService.createBatch(jobType, params, scheduledJobId).getId();
    }

    /** item 统计（PENDING/SUCCEEDED/FAILED/SKIPPED 四态计数）。 */
    public record ItemStatistics(int pending, int succeeded, int failed, int skipped) {

        public int total() {
            return pending + succeeded + failed + skipped;
        }
    }

    /** 批次状态聚合：批次头 + item 统计 + 最近一次 job_run（无运行记录时为 null）。 */
    public record BatchStatusView(BatchJob job, ItemStatistics itemStatistics, JobRun latestRun) {
    }

    /**
     * 查询批次状态与统计（运行日志验收口径）：批次终态来自 batch_job（唯一来源），
     * item 统计来自 batch_item 按 status 分组计数，最近 job_run 为最新一条运行记录。
     * 批次不存在返回 null。
     */
    @Transactional(readOnly = true)
    public BatchStatusView status(long batchId) {
        BatchJob job = batchJobService.getById(batchId);
        if (job == null) {
            return null;
        }
        Map<BatchItemStatus, Integer> counts = new EnumMap<>(BatchItemStatus.class);
        List<BatchItem> items = batchItemService.listByBatch(batchId);
        for (BatchItem item : items) {
            counts.merge(item.getStatus(), 1, Integer::sum);
        }
        ItemStatistics statistics = new ItemStatistics(
                counts.getOrDefault(BatchItemStatus.PENDING, 0),
                counts.getOrDefault(BatchItemStatus.SUCCEEDED, 0),
                counts.getOrDefault(BatchItemStatus.FAILED, 0),
                counts.getOrDefault(BatchItemStatus.SKIPPED, 0));
        List<JobRun> runs = runMapper.selectByBatchId(batchId);
        JobRun latestRun = runs.isEmpty() ? null : runs.get(runs.size() - 1);
        return new BatchStatusView(job, statistics, latestRun);
    }

    /**
     * 重跑：仅 INTERRUPTED 可重置回 PENDING（可安全重跑——重跑后 PENDING 再认领，
     * item 处理幂等）；FAILED 批次的重跑由业务侧选数天然覆盖（下个批次重新选出仍需处理的项）。
     * 返回 false 表示批次不存在或状态不允许重跑。
     */
    @Transactional
    public boolean rerun(long batchId) {
        return batchJobService.rerun(batchId);
    }
}
