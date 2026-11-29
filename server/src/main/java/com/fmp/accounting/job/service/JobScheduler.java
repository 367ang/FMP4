package com.fmp.accounting.job.service;

import com.fmp.accounting.job.domain.ScheduledJob;
import com.fmp.accounting.job.infra.ScheduledJobMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import org.springframework.scheduling.support.CronExpression;

/**
 * 计划任务调度器（P3-11 / issue #15，概要设计 §8.1：调度器只创建 batch_job，不直接执行业务）。
 *
 * <p>固定间隔扫描 {@code scheduled_job} 中 enabled 且 {@code next_run_at} 已到期（含从未排期）
 * 的行：按 cron 推进下一次执行时间，CAS（{@code UPDATE ... WHERE next_run_at = 旧值}，
 * null 以 IS NOT DISTINCT FROM 匹配）防并发双触发——多实例同时扫描时仅一个周期成功创建批次；
 * 极端并发下重复批次由 worker 侧同类型互斥（advisory lock）兜底，重复 item 由 item_key 幂等兜底
 * （「重复触发不叠加」三层防线：调度指针 CAS → 同类型互斥 → 明细幂等）。
 *
 * <p>批次执行材料 = {@code scheduled_job.job_type + params}；执行由 worker 按 shared
 * {@code BatchHandler} SPI 编排（本类不依赖任何业务模块）。cron 解析失败属配置错误：
 * 记日志跳过该行，不中断其他计划任务的调度（异常纪律同 worker，红线 5）。
 * next_run_at/last_run_at 是调度元数据（V21），非业务规则行为。
 */
@Service
public class JobScheduler {

    private static final Logger log = LoggerFactory.getLogger(JobScheduler.class);

    private final ScheduledJobMapper scheduledJobMapper;
    private final BatchJobService batchJobService;
    private final boolean enabled;

    public JobScheduler(ScheduledJobMapper scheduledJobMapper,
                        BatchJobService batchJobService,
                        @Value("${fmp.job.scheduler.enabled:true}") boolean enabled) {
        this.scheduledJobMapper = scheduledJobMapper;
        this.batchJobService = batchJobService;
        this.enabled = enabled;
    }

    /**
     * 调度扫描入口：逐个到期计划 CAS 推进并创建批次。测试可直调（同步完成）。
     */
    @Scheduled(fixedDelayString = "${fmp.job.scheduler.interval-ms:60000}")
    public void tick() {
        if (!enabled) {
            return;
        }
        try {
            triggerDueJobs();
        } catch (Exception e) {
            // 红线 5：调度入口兜底捕获，不得让 @Scheduled 线程死亡
            log.error("计划任务调度扫描异常（已捕获，不影响下次调度）", e);
        }
    }

    /** 扫描到期计划 → CAS 推进调度指针 → 创建批次。 */
    void triggerDueJobs() {
        OffsetDateTime now = OffsetDateTime.now();
        for (ScheduledJob job : scheduledJobMapper.selectDueForTrigger(now)) {
            OffsetDateTime next;
            try {
                CronExpression cron = CronExpression.parse(job.getCron());
                next = cron.next(now);
            } catch (IllegalArgumentException e) {
                log.warn("计划任务 cron 非法，跳过调度, jobCode={}, cron={}", job.getJobCode(), job.getCron());
                continue;
            }
            if (next == null) {
                // cron 不再产生后续执行时间（如固定过去时点）：视为到期完成，CAS 清排期避免反复触发
                log.warn("计划任务 cron 无后续执行时间, jobCode={}", job.getJobCode());
                continue;
            }
            // CAS 防并发双触发：仅当 next_run_at 仍为扫描所见旧值时推进并记 last_run_at
            int rows = scheduledJobMapper.advanceNextRunAtCas(job.getId(), job.getNextRunAt(), next, now);
            if (rows == 0) {
                log.info("计划任务已被其他调度周期触发，本周期放弃, jobCode={}", job.getJobCode());
                continue;
            }
            createBatchFor(job);
            log.info("计划任务到期创建批次, jobCode={}, jobType={}, batchScheduledNext={}, lastRun={}",
                    job.getJobCode(), job.getJobType(), next, now);
        }
    }

    /**
     * 为单个计划任务创建执行批次（工单 09：调度到期触发与「立即执行 run-now」共用）。
     * 只创建 PENDING 批次，不推进调度指针（run-now 不影响 cron 排期）。
     *
     * @return batchId（batch_job 主键）
     */
    public long createBatchFor(ScheduledJob job) {
        return batchJobService.createBatch(job.getJobType(), job.getParams(), job.getId()).getId();
    }
}
