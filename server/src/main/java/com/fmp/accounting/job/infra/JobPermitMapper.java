package com.fmp.accounting.job.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 数据库运行许可（job_permit 表）。
 * 全局并发上限 3 由表上 slot_no 的 CHECK 与 PK 约束硬保证，与实例数无关。
 */
@Mapper
public interface JobPermitMapper {

    /**
     * 尝试占用指定 slot。返回占用到的 slot_no；该 slot 已被占（PK 冲突 DO NOTHING）
     * 或本批次已持有许可（uk_job_permit_batch 冲突 DO NOTHING）时返回 null。
     * 调用方负责循环尝试各 slot 并区分“已满”与“冲突重试”。
     */
    Integer tryAcquireSlot(@Param("slotNo") int slotNo,
                           @Param("batchId") long batchId,
                           @Param("jobType") String jobType,
                           @Param("workerId") String workerId);

    /** 释放指定批次持有的许可（finish/interrupt/rerun 前调用）。 */
    int releaseByBatchId(@Param("batchId") long batchId);

    int countHeld();
}
