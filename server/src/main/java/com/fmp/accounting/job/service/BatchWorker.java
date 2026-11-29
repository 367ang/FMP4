package com.fmp.accounting.job.service;

import com.fmp.accounting.job.domain.BatchItem;
import com.fmp.accounting.job.domain.BatchItemStatus;
import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.shared.batch.BatchContext;
import com.fmp.accounting.shared.batch.BatchHandler;
import com.fmp.accounting.shared.batch.BatchItemResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 批处理运行循环（P3-11 / issue #15，概要设计 §8.1 worker 语义的落地）。
 * 全部并发/租约/重跑机制复用 {@link BatchJobService}（不另建框架）：
 * <ol>
 *   <li>逐类型认领 PENDING 批次（仅限本实例已注册 handler 的 jobType；认领失败静默试下一类型）；</li>
 *   <li>按 {@code jobType} 取 {@link BatchHandler}（shared SPI）编排处理（认领已保证类型可处理）；</li>
 *   <li>prepare → selectItemKeys → 逐 item 经 {@link BatchItemService#declareIfAbsent}
 *       幂等落库（item_key 同批次唯一，重复批次/重跑不重复执行）→ processItem → item 置终态；</li>
 *   <li>批次终态：锁丢失 INTERRUPTED（可安全重跑）/ 存在失败项 FAILED / 其余 SUCCEEDED；
 *       prepare/selectItemKeys 未预期异常置 INTERRUPTED（重跑依赖 item 幂等）。</li>
 * </ol>
 *
 * <p><b>心跳与锁丢失</b>：独立 {@code @Scheduled} 心跳任务对本实例注册表中全部 RUNNING
 * 批次续租（worker_id 匹配本实例）；续租失败（锁已被守护中断或被他实例接管）即标记
 * lockLost，处理循环在下一个 item 边界停止——锁丢失即停止处理（§8.1）。
 * 批次处理注册 {@link #registry}（batchId → 上下文），处理结束移除。
 *
 * <p><b>认领语义（P3-11）</b>：逐类型认领——只认领本实例已注册 {@link BatchHandler} 的
 * {@code jobType}（按类型名确定性顺序），批次只会被具备处理能力的实例认领；
 * 认领失败（无可领/被互斥）静默试下一类型，全部无领即本周期结束。
 * 未注册任何 handler 的任务类型批次保持 PENDING（调度侧可见的积压信号），
 * 防止被无处理能力的实例抢走后置 FAILED 造成无效失败与反复创建循环。
 *
 * <p><b>异常纪律</b>（红线 5）：调度入口整体捕获异常并记日志，任何异常不得让
 * {@code @Scheduled} 线程死亡。与心跳任务并行依赖调度线程池 ≥ 2
 * （application.yml {@code spring.task.scheduling.pool.size}）。
 */
@Service
public class BatchWorker {

    private static final Logger log = LoggerFactory.getLogger(BatchWorker.class);

    /** batch_item.result_message 列宽（VARCHAR(1024)） */
    private static final int RESULT_MESSAGE_MAX = 1024;

    private final BatchJobService batchJobService;
    private final BatchItemService batchItemService;
    /** 已注册 handler 登记（与任务中心 jobType 校验共用单一来源） */
    private final BatchHandlerRegistry handlerRegistry;
    /** 本实例 worker 标识（租约持有者；心跳与 finish 均按此匹配） */
    private final String workerId = BatchJobService.newWorkerId();

    /** 本实例处理中批次注册表：batchId → 运行上下文（心跳任务遍历续租，处理循环读锁状态）。 */
    private final ConcurrentHashMap<Long, RunContext> registry = new ConcurrentHashMap<>();

    /** 单批次运行上下文：rowVersion 为认领时快照（心跳不改版本），lockLost 由心跳任务置位。 */
    private static final class RunContext {
        final String workerId;
        final int rowVersion;
        volatile boolean lockLost;

        RunContext(String workerId, int rowVersion) {
            this.workerId = workerId;
            this.rowVersion = rowVersion;
        }
    }

    private final boolean enabled;

    public BatchWorker(BatchJobService batchJobService,
                       BatchItemService batchItemService,
                       BatchHandlerRegistry handlerRegistry,
                       @Value("${fmp.job.worker.enabled:true}") boolean enabled) {
        this.batchJobService = batchJobService;
        this.batchItemService = batchItemService;
        this.handlerRegistry = handlerRegistry;
        this.enabled = enabled;
    }

    /**
     * 工作循环入口：认领并处理一个批次。测试可直调（同步完成，免等待轮询）。
     */
    @Scheduled(fixedDelayString = "${fmp.job.worker.interval-ms:5000}")
    public void tick() {
        if (!enabled) {
            return;
        }
        try {
            claimAndRun();
        } catch (Exception e) {
            // 红线 5：调度入口兜底捕获，不得让 @Scheduled 线程死亡
            log.error("批处理工作循环异常（已捕获，不影响下次调度）", e);
        }
    }

    /** 认领 → 编排 handler → 终态。逐类型认领（按本实例已注册 handler 的 jobType，确定性顺序）；
     *  认领失败（无可领/被互斥）静默试下一类型，全部无领即返回。 */
    void claimAndRun() {
        for (String jobType : handlerRegistry.registeredTypes().stream().sorted().collect(java.util.stream.Collectors.toList())) {
            BatchJobService.ClaimResult result = batchJobService.claim(jobType, workerId);
            if (result.claimed()) {
                runClaimed(result.batchId(), jobType);
                return; // 每周期处理一个批次，其余积压留给后续周期
            }
        }
    }

    /** 处理一个已认领批次（jobType 必为本实例已注册 handler 的类型）。 */
    private void runClaimed(long batchId, String jobType) {
        // 认领事务提交后重读：状态 RUNNING、row_version 已递增（后续心跳/finish 的 CAS 依据）
        BatchJob job = batchJobService.getById(batchId);
        if (job == null || job.getStatus() != BatchStatus.RUNNING) {
            return;
        }
        BatchHandler handler = handlerRegistry.get(jobType);
        if (handler == null) {
            // 认领按 handler 类型循环，理论不可达；保留兜底防御（配置错误留痕）
            batchJobService.finish(batchId, workerId, job.getRowVersion(), BatchStatus.FAILED,
                    "jobType 无对应 BatchHandler（业务模块未注册 SPI 实现）：" + jobType);
            return;
        }

        RunContext ctx = new RunContext(workerId, job.getRowVersion());
        registry.put(batchId, ctx);
        try {
            log.info("批次开始处理, batchId={}, jobType={}, workerId={}", batchId, jobType, workerId);
            // 批次上下文：创建时刻取自 batch_job（业务模块不得读该表），
            // 相对日期窗口以创建时刻为基准解析（避免 23:59 建批、00:00 认领导致 TODAY 归错期）
            handler.prepare(new BatchContext(batchId, job.getCreatedAt(), job.getScheduledJobId()), job.getParams());
            List<String> itemKeys = handler.selectItemKeys(batchId, job.getParams());
            boolean anyFailed = false;
            for (String itemKey : itemKeys) {
                if (ctx.lockLost) {
                    // 锁丢失即停止处理：剩余 item 留给重跑（rerun 后 PENDING 再认领）
                    log.warn("批次租约锁丢失，停止处理, batchId={}", batchId);
                    break;
                }
                anyFailed |= processOneItem(handler, batchId, itemKey, job.getParams());
            }
            finishBatch(batchId, ctx, anyFailed);
        } catch (Exception e) {
            // prepare/selectItemKeys 等未预期异常：INTERRUPTED（可安全重跑，rerun 后幂等续做）
            log.error("批次处理未预期异常，置 INTERRUPTED, batchId={}", batchId, e);
            batchJobService.finish(batchId, workerId, ctx.rowVersion, BatchStatus.INTERRUPTED,
                    truncate("处理异常：" + e.getMessage()));
        } finally {
            registry.remove(batchId);
        }
    }

    /** 单 item 处理：幂等声明 → processItem（异常捕获记失败）→ 置终态。返回是否失败。 */
    private boolean processOneItem(BatchHandler handler, long batchId, String itemKey, String params) {
        BatchItem item = batchItemService.declareIfAbsent(batchId, itemKey);
        if (item == null) {
            // 已终态（上次运行已完成/失败/跳过）：幂等跳过，不重复执行
            return false;
        }
        BatchItemResult result;
        try {
            result = handler.processItem(batchId, itemKey, params);
        } catch (Exception e) {
            log.error("批次明细处理异常, batchId={}, itemKey={}", batchId, itemKey, e);
            result = BatchItemResult.fail("处理异常：" + e.getMessage());
        }
        batchItemService.finish(item.getId(), item.getRowVersion(),
                result.success() ? BatchItemStatus.SUCCEEDED : BatchItemStatus.FAILED,
                truncate(result.message()));
        if (!result.success()) {
            log.warn("批次明细处理失败, batchId={}, itemKey={}, message={}", batchId, itemKey, result.message());
        }
        return !result.success();
    }

    /** 批次终态：锁丢失 INTERRUPTED（finish 的 CAS 在锁已被接管时自然失配，无害）；否则按失败项判定。 */
    private void finishBatch(long batchId, RunContext ctx, boolean anyFailed) {
        if (ctx.lockLost) {
            batchJobService.finish(batchId, ctx.workerId, ctx.rowVersion,
                    BatchStatus.INTERRUPTED, "租约心跳丢失，停止处理（可重跑）");
            return;
        }
        batchJobService.finish(batchId, ctx.workerId, ctx.rowVersion,
                anyFailed ? BatchStatus.FAILED : BatchStatus.SUCCEEDED,
                anyFailed ? "存在处理失败的明细（重跑由业务选数覆盖）" : null);
    }

    /**
     * 心跳（独立调度任务）：对本实例全部处理中批次续租；失败即置 lockLost
     * （处理循环在下一个 item 边界停止）。异常捕获不外抛。
     */
    @Scheduled(fixedDelayString = "${fmp.job.worker.heartbeat-interval-ms:15000}")
    public void heartbeat() {
        if (!enabled || registry.isEmpty()) {
            return;
        }
        try {
            for (Map.Entry<Long, RunContext> entry : registry.entrySet()) {
                RunContext ctx = entry.getValue();
                boolean ok = batchJobService.heartbeat(entry.getKey(), ctx.workerId, ctx.rowVersion);
                if (!ok) {
                    ctx.lockLost = true;
                    log.warn("批次租约续租失败（锁已丢失）, batchId={}", entry.getKey());
                }
            }
        } catch (Exception e) {
            log.error("租约心跳任务异常（已捕获）", e);
        }
    }

    /**
     * 超时守护（独立调度任务）：周期中断租约已过期仍 RUNNING 的批次为 INTERRUPTED
     * （worker 进程崩溃兜底，使其可被 rerun）。复用 {@link BatchJobService#interruptExpired()}。
     */
    @Scheduled(fixedDelayString = "${fmp.job.worker.interrupt-interval-ms:30000}")
    public void interruptExpired() {
        if (!enabled) {
            return;
        }
        try {
            int count = batchJobService.interruptExpired();
            if (count > 0) {
                log.warn("超时守护中断过期批次 {} 个", count);
            }
        } catch (Exception e) {
            log.error("超时守护任务异常（已捕获）", e);
        }
    }

    private static String truncate(String message) {
        if (message == null || message.length() <= RESULT_MESSAGE_MAX) {
            return message;
        }
        return message.substring(0, RESULT_MESSAGE_MAX);
    }
}
