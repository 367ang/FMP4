package com.fmp.accounting.job.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * PostgreSQL advisory lock（事务级，随事务结束自动释放）。
 * 同类型任务互斥：key = hashtext(job_type)。
 * 用 xact 变体，事务提交/回滚即自动释放，不存在连接归还池后残留锁的问题。
 */
@Mapper
public interface AdvisoryLockMapper {

    /**
     * 尝试取事务级 advisory 锁（不阻塞）。返回 true 表示拿到，事务提交/回滚自动释放。
     */
    @Select("SELECT pg_try_advisory_xact_lock(hashtext(#{jobType}))")
    boolean tryLock(@Param("jobType") String jobType);
}
