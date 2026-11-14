package com.fmp.accounting.job.infra;

import com.fmp.accounting.job.domain.JobRun;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * job_run Mapper。只追加，不更新历史。
 */
@Mapper
public interface JobRunMapper {

    int insert(JobRun run);

    /** 心跳时只更新当前 RUNNING 那条的 heartbeat_at。 */
    int touchHeartbeat(@Param("id") long id,
                       @Param("expectedVersion") int expectedVersion,
                       @Param("heartbeatAt") OffsetDateTime heartbeatAt);

    int finishWithCas(@Param("id") long id,
                      @Param("expectedVersion") int expectedVersion,
                      @Param("targetStatus") String targetStatus,
                      @Param("errorMessage") String errorMessage,
                      @Param("finishedAt") OffsetDateTime finishedAt);

    List<JobRun> selectByBatchId(@Param("batchId") long batchId);
}
