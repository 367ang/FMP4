package com.fmp.accounting.job.service;

import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.domain.JobRun;
import com.fmp.accounting.job.infra.AdvisoryLockMapper;
import com.fmp.accounting.job.infra.BatchJobMapper;
import com.fmp.accounting.job.infra.JobPermitMapper;
import com.fmp.accounting.job.infra.JobRunMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 批次认领、租约心跳、状态机、并发限制、超时中断与重跑。
 *
 * <p>并发控制两条线（§8.1）：
 * <ul>
 *   <li>同类型互斥：pg_try_advisory_xact_lock(hashtext(job_type))，随事务释放；</li>
 *   <li>异类全局上限：job_permit 表 slot 1..3，PK 约束保证全局最多 3，与实例数无关。</li>
 * </ul>
 *
 * <p>所有状态迁移走前置状态 + row_version CAS，影响行数为 0 即停止（红线 5）。
 */
@Service
public class BatchJobService {

    /** 租约时长。心跳应在此间隔内续期。 */
    static final Duration LEASE = Duration.ofSeconds(30);

    private final BatchJobMapper batchMapper;
    private final JobRunMapper runMapper;
    private final JobPermitMapper permitMapper;
    private final AdvisoryLockMapper advisoryLockMapper;
    private final BatchItemService batchItemService;

    public BatchJobService(BatchJobMapper batchMapper,
                           JobRunMapper runMapper,
                           JobPermitMapper permitMapper,
                           AdvisoryLockMapper advisoryLockMapper,
                           BatchItemService batchItemService) {
        this.batchMapper = batchMapper;
        this.runMapper = runMapper;
        this.permitMapper = permitMapper;
        this.advisoryLockMapper = advisoryLockMapper;
        this.batchItemService = batchItemService;
    }

    /**
     * 新建批次（调度器或手工触发只创建，不直接执行）。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public BatchJob createBatch(String jobType, String params, Long scheduledJobId) {
        BatchJob job = new BatchJob();
        job.setJobType(jobType);
        job.setStatus(BatchStatus.PENDING);
        job.setParams(params);
        job.setScheduledJobId(scheduledJobId);
        batchMapper.insert(job);
        return job;
    }

    public BatchJob getById(long id) {
        return batchMapper.selectById(id);
    }

    /**
     * 认领结果。failure 非空表示未能认领的原因，便于调用方区分“没有可领的”与“被互斥”。
     */
    public record ClaimResult(Long batchId, String workerId, String failure) {
        static ClaimResult ok(Long batchId, String workerId) {
            return new ClaimResult(batchId, workerId, null);
        }

        static ClaimResult fail(String reason) {
            return new ClaimResult(null, null, reason);
        }

        public boolean claimed() {
            return batchId != null;
        }
    }

    /**
     * 认领一个待执行批次并置为 RUNNING。
     *
     * <p>流程：SKIP LOCKED 选行 → 同类型 advisory 锁 → 全局许可 → CAS 置 RUNNING → 落 job_run。
     * 任一步失败即放弃并回滚，不留半成品状态。
     *
     * @param jobType 限定类型；null 表示不限类型
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public ClaimResult claim(String jobType, String workerId) {
        List<BatchJob> candidates = batchMapper.selectPendingForUpdateSkipLocked(jobType, 1);
        if (candidates.isEmpty()) {
            return ClaimResult.fail("no_pending");
        }
        BatchJob job = candidates.get(0);

        // 同类型互斥（事务级 advisory lock）。先判互斥：失败时事务尚未写许可，返回即提交，无残留。
        if (!advisoryLockMapper.tryLock(job.getJobType())) {
            return ClaimResult.fail("type_mutex");
        }

        // 重跑的批次可能残留旧许可（上次中断未释放）：先清再占，保证 uk_job_permit_batch 不冲突
        permitMapper.releaseByBatchId(job.getId());

        // 异类全局上限 3（数据库许可）：逐 slot 尝试，并发冲突时让出给下一个 slot
        Integer slot = acquirePermit(job.getId(), job.getJobType(), workerId);
        if (slot == null) {
            // 回滚释放已持有的 advisory lock 与 slot，不残留
            throw new ClaimConflictException("全局许可已满（上限 3）");
        }

        int updated = batchMapper.claimToRunning(
                job.getId(), job.getRowVersion(), workerId,
                OffsetDateTime.now().plus(LEASE), OffsetDateTime.now());
        if (updated == 0) {
            // 被别人抢先或状态已变，回滚让 advisory lock 与许可一起释放
            throw new ClaimConflictException("批次 " + job.getId() + " 认领冲突");
        }

        JobRun run = new JobRun();
        run.setBatchId(job.getId());
        run.setWorkerId(workerId);
        run.setStatus("RUNNING");
        runMapper.insert(run);

        return ClaimResult.ok(job.getId(), workerId);
    }

    /**
     * 心跳续租。仅当前持有者且仍 RUNNING 时有效；返回 false 表示锁已丢失，调用方必须停止。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public boolean heartbeat(long batchId, String workerId, int expectedVersion) {
        int rows = batchMapper.heartbeat(batchId, workerId, expectedVersion,
                OffsetDateTime.now().plus(LEASE));
        return rows == 1;
    }

    /**
     * 批次置终态（SUCCEEDED / FAILED / INTERRUPTED），并释放全局许可。
     * 同类型 advisory 锁随本事务提交自动释放。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public boolean finish(long batchId, String workerId, int expectedVersion,
                          BatchStatus target, String errorMessage) {
        Objects.requireNonNull(target, "target");
        if (target == BatchStatus.PENDING || target == BatchStatus.RUNNING) {
            throw new IllegalArgumentException("finish 只能置终态");
        }
        int rows = batchMapper.finishWithCas(batchId, expectedVersion, workerId,
                target.name(), errorMessage, OffsetDateTime.now());
        if (rows == 0) {
            return false;
        }
        permitMapper.releaseByBatchId(batchId);
        finishLatestRun(batchId, target.name(), errorMessage);
        return true;
    }

    /**
     * 重跑：INTERRUPTED / FAILED 可重置回 PENDING（工单 09 放宽）。重跑不重建明细，
     * 靠 item_key 幂等跳过已处理项；FAILED 批次的失败明细已是终态，必须与批次重置
     * 同事务把它们 CAS 置回 PENDING，否则重跑不会补做（selectItemKeys 幂等声明跳过终态项）。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public boolean rerun(long batchId) {
        BatchJob job = batchMapper.selectById(batchId);
        if (job == null) {
            return false;
        }
        int rows = batchMapper.resetForRerun(batchId, job.getRowVersion(), OffsetDateTime.now());
        if (rows == 1 && job.getStatus() == BatchStatus.FAILED) {
            batchItemService.resetFailedToPending(batchId);
        }
        return rows == 1;
    }

    /**
     * 超时守护：把 lock_until 已过期但仍 RUNNING 的批次标记为 INTERRUPTED（协作取消的兜底），
     * 释放其许可，使其可被 rerun。真实协作取消由执行循环配合 statement_timeout 完成。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public int interruptExpired() {
        OffsetDateTime now = OffsetDateTime.now();
        int count = 0;
        for (BatchJob job : batchMapper.selectExpiredRunning(now)) {
            int rows = batchMapper.markInterruptedIfExpired(
                    job.getId(), job.getRowVersion(), now, "租约超时");
            if (rows == 1) {
                permitMapper.releaseByBatchId(job.getId());
                finishLatestRun(job.getId(), "INTERRUPTED", "租约超时");
                count++;
            }
        }
        return count;
    }

    /** 把该批次最新一条 RUNNING 的 job_run 置为对应终态。 */
    private void finishLatestRun(long batchId, String targetStatus, String errorMessage) {
        List<JobRun> runs = runMapper.selectByBatchId(batchId);
        for (int i = runs.size() - 1; i >= 0; i--) {
            JobRun r = runs.get(i);
            if ("RUNNING".equals(r.getStatus())) {
                runMapper.finishWithCas(r.getId(), r.getRowVersion(),
                        targetStatus, errorMessage, OffsetDateTime.now());
                return;
            }
        }
    }

    /**
     * 逐 slot 尝试占用全局许可（1..3）。返回占用到的 slot；全部失败返回 null。
     * 并发下同一 slot 的 PK 冲突返回 null，继续试下一 slot，避免误判“已满”。
     */
    private Integer acquirePermit(long batchId, String jobType, String workerId) {
        for (int slot = 1; slot <= 3; slot++) {
            Integer got = permitMapper.tryAcquireSlot(slot, batchId, jobType, workerId);
            if (got != null) {
                return got;
            }
        }
        return null;
    }

    /** 生成默认 worker 标识。 */
    public static String newWorkerId() {
        return "worker-" + UUID.randomUUID();
    }

    /**
     * 认领冲突信号。触发事务回滚，让 advisory lock 与许可随事务释放。
     */
    static final class ClaimConflictException extends RuntimeException {
        ClaimConflictException(String message) {
            super(message);
        }
    }
}
