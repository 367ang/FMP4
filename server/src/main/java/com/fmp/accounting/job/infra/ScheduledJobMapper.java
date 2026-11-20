package com.fmp.accounting.job.infra;

import com.fmp.accounting.job.domain.ScheduledJob;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * scheduled_job Mapper。
 */
@Mapper
public interface ScheduledJobMapper {

    int insert(ScheduledJob job);

    ScheduledJob selectById(@Param("id") long id);

    ScheduledJob selectByCode(@Param("jobCode") String jobCode);

    List<ScheduledJob> selectEnabled();

    /**
     * 到期扫描（V21）：enabled 且 next_run_at 已到（含从未排期的 null 行），
     * 供调度器按 cron 到期创建批次。按 id 升序保证多行到期时的确定性顺序。
     */
    List<ScheduledJob> selectDueForTrigger(@Param("now") OffsetDateTime now);

    /**
     * CAS 推进调度指针（V21 重复触发不叠加）：仅当 next_run_at 仍等于期望旧值时生效
     * （null 用 IS NOT DISTINCT FROM 匹配），成功时写入新 next_run_at 并记 last_run_at。
     * 影响行数 0 表示并发下另一调度周期已触发，本周期放弃。
     */
    int advanceNextRunAtCas(@Param("id") long id,
                            @Param("expectedNextRunAt") OffsetDateTime expectedNextRunAt,
                            @Param("nextRunAt") OffsetDateTime nextRunAt,
                            @Param("lastRunAt") OffsetDateTime lastRunAt);

    /** CAS 启停，避免并发覆盖。 */
    int setEnabledWithCas(@Param("id") long id,
                          @Param("expectedVersion") int expectedVersion,
                          @Param("enabled") boolean enabled);
}
