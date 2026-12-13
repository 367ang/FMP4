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

    /** 运行日志列表总数（工单 09：batchId/status/创建日期范围筛选）。 */
    long countPage(@Param("batchId") Long batchId,
                   @Param("status") String status,
                   @Param("dateFrom") java.time.LocalDate dateFrom,
                   @Param("dateTo") java.time.LocalDate dateTo);

    /** 运行日志列表分页（按 id 倒序）。 */
    List<JobRun> selectPage(@Param("batchId") Long batchId,
                            @Param("status") String status,
                            @Param("dateFrom") java.time.LocalDate dateFrom,
                            @Param("dateTo") java.time.LocalDate dateTo,
                            @Param("sortField") String sortField,
                            @Param("sortOrder") String sortOrder,
                            @Param("limit") int limit,
                            @Param("offset") int offset);
}
