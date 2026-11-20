package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.TargetRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 目标层 Mapper（ingestion 模块表属主）。
 */
@Mapper
public interface TargetRecordMapper {

    /**
     * 幂等插入：source_record_key 冲突时不覆盖（重复推送不生成重复目标事实，§8.2）。
     *
     * @return 1=首次插入；0=重复键被忽略
     */
    int insertOnConflictDoNothing(TargetRecord record);

    TargetRecord findBySourceRecordKey(@Param("sourceRecordKey") String sourceRecordKey);

    /**
     * 显式更正 CAS（P3-W4-08）：前置 {@code accounting_status='NEW'} AND {@code row_version}
     * 条件更新（账务红线第 5 条），成功则 {@code source_version + 1}、{@code row_version + 1}、
     * 刷新 {@code updated_at}。影响行数为 0 = 目标非 NEW / 并发版本冲突，调用方按 409 处理；
     * 新 {@code source_version} 由调用方在同一事务内重查获得（本事务行锁保护，无并发窗口）。
     *
     * @return 影响行数（0 或 1）
     */
    int correctIfNewBySourceRecordKey(@Param("sourceRecordKey") String sourceRecordKey,
                                      @Param("rowVersion") Integer rowVersion);

    long count();
}
