package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.TargetRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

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
     * 按主键查询目标记录（P3-W4-09 穿透详情定位）。
     */
    TargetRecord findById(@Param("id") Long id);

    /**
     * 目标记录分页查询（P3-W4-09 目标记录列表 /target-records）：targetType/accountingStatus
     * 精确、bizNo/sourceRecordKey 精确（业务键定位）、accountingDateFrom/To 为会计日期范围
     * （含两端）；排序契约（ADR-0010）由 {@code sortField}/{@code sortOrder} 白名单控制，
     * 默认按 accounting_date 倒序 + id 倒序（同日稳定）。
     */
    List<TargetRecord> selectPage(@Param("targetType") String targetType,
                                  @Param("accountingStatus") String accountingStatus,
                                  @Param("accountingDateFrom") java.time.LocalDate accountingDateFrom,
                                  @Param("accountingDateTo") java.time.LocalDate accountingDateTo,
                                  @Param("bizNo") String bizNo,
                                  @Param("sourceRecordKey") String sourceRecordKey,
                                  @Param("sortField") String sortField,
                                  @Param("sortOrder") String sortOrder,
                                  @Param("limit") int limit,
                                  @Param("offset") int offset);

    /** 目标记录分页总数（过滤条件与 {@link #selectPage} 一致） */
    long countPage(@Param("targetType") String targetType,
                   @Param("accountingStatus") String accountingStatus,
                   @Param("accountingDateFrom") java.time.LocalDate accountingDateFrom,
                   @Param("accountingDateTo") java.time.LocalDate accountingDateTo,
                   @Param("bizNo") String bizNo,
                   @Param("sourceRecordKey") String sourceRecordKey);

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
