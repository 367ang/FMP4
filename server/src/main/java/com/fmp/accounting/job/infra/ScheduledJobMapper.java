package com.fmp.accounting.job.infra;

import com.fmp.accounting.job.domain.ScheduledJob;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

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

    /** CAS 启停，避免并发覆盖。 */
    int setEnabledWithCas(@Param("id") long id,
                          @Param("expectedVersion") int expectedVersion,
                          @Param("enabled") boolean enabled);
}
