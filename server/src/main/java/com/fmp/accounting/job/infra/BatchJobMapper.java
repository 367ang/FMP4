package com.fmp.accounting.job.infra;

import com.fmp.accounting.job.domain.BatchJob;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * batch_job Mapper。认领、心跳、状态迁移全部走前置状态 + row_version 的 CAS。
 * 影响行数为 0 即放弃，绝不覆盖式更新（红线 5）。
 */
@Mapper
public interface BatchJobMapper {

    /**
     * SKIP LOCKED 认领：选出 status='PENDING' 且（lock_until 为空或已过期）的批次，
     * FOR UPDATE SKIP LOCKED 跳过已被其他连接锁住的行。
     * 必须在事务内调用；调用方负责随后的 CAS 置 RUNNING。
     */
    List<BatchJob> selectPendingForUpdateSkipLocked(@Param("jobType") String jobType,
                                                    @Param("limit") int limit);

    /**
     * CAS 置 RUNNING：仅当仍是 PENDING 且 row_version 匹配时生效。
     * 返回影响行数；0 表示被别人抢先或状态已变，调用方必须停止。
     */
    int claimToRunning(@Param("id") long id,
                       @Param("expectedVersion") int expectedVersion,
                       @Param("lockedBy") String lockedBy,
                       @Param("lockUntil") OffsetDateTime lockUntil,
                       @Param("startedAt") OffsetDateTime startedAt);

    /**
     * 租约心跳：仅当当前持有者是 lockedBy 且仍处于 RUNNING 时续期 lock_until。
     * 返回影响行数；0 表示锁已丢失，调用方必须停止。
     */
    int heartbeat(@Param("id") long id,
                  @Param("lockedBy") String lockedBy,
                  @Param("expectedVersion") int expectedVersion,
                  @Param("newLockUntil") OffsetDateTime newLockUntil);

    /**
     * CAS 终态：RUNNING → SUCCEEDED / FAILED / INTERRUPTED。
     * 返回影响行数；0 表示状态已被别人改变，停止。
     */
    int finishWithCas(@Param("id") long id,
                      @Param("expectedVersion") int expectedVersion,
                      @Param("lockedBy") String lockedBy,
                      @Param("targetStatus") String targetStatus,
                      @Param("errorMessage") String errorMessage,
                      @Param("finishedAt") OffsetDateTime finishedAt);

    /**
     * CAS 重跑重置：INTERRUPTED / FAILED → PENDING，清空锁，retry_count+1（工单 09 放宽）。
     * 仅允许从终态重置，保证不能重置正在运行的批次；FAILED 时调用方须同事务把失败明细回置 PENDING。
     */
    int resetForRerun(@Param("id") long id,
                      @Param("expectedVersion") int expectedVersion,
                      @Param("updatedAt") OffsetDateTime updatedAt);

    BatchJob selectById(@Param("id") long id);

    int insert(BatchJob batchJob);

    /** 供超时守护线程批量捞起 RUNNING 但 lock_until 已过期的批次。 */
    List<BatchJob> selectExpiredRunning(@Param("now") OffsetDateTime now);

    /** 守护线程把过期 RUNNING 置为 INTERRUPTED（CAS，只有仍过期才生效）。 */
    int markInterruptedIfExpired(@Param("id") long id,
                                 @Param("expectedVersion") int expectedVersion,
                                 @Param("now") OffsetDateTime now,
                                 @Param("errorMessage") String errorMessage);

    /** 批次列表总数（工单 09：jobType/status/创建日期范围筛选）。 */
    long countPage(@Param("jobType") String jobType,
                   @Param("status") String status,
                   @Param("dateFrom") java.time.LocalDate dateFrom,
                   @Param("dateTo") java.time.LocalDate dateTo);

    /** 批次列表分页（按 id 倒序），统计由 BatchItemMapper.countByBatchIds 聚合补齐。 */
    List<BatchJob> selectPage(@Param("jobType") String jobType,
                              @Param("status") String status,
                              @Param("dateFrom") java.time.LocalDate dateFrom,
                              @Param("dateTo") java.time.LocalDate dateTo,
                              @Param("sortField") String sortField,
                              @Param("sortOrder") String sortOrder,
                              @Param("limit") int limit,
                              @Param("offset") int offset);
}
