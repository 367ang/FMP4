package com.fmp.accounting.accounting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 事件账务查询 Mapper（P4-12 只读；target_record/interface_line 属主为 ingestion，
 * SQL 层面只读引用——账务处理域驱动账务状态列的既定模式，Java 依赖不引入 ingestion）。
 */
@Mapper
public interface EventRecordQueryMapper {

    /**
     * 事件目标记录分页（target_type + 日期范围 + 可选状态/bizNo，确定性排序）。
     */
    List<Map<String, Object>> selectRecordPage(@Param("targetType") String targetType,
                                               @Param("dateFrom") LocalDate dateFrom,
                                               @Param("dateTo") LocalDate dateTo,
                                               @Param("status") String status,
                                               @Param("bizNo") String bizNo,
                                               @Param("offset") int offset,
                                               @Param("limit") int limit);

    /**
     * 事件目标记录计数（同筛选条件）。
     */
    long countRecords(@Param("targetType") String targetType,
                      @Param("dateFrom") LocalDate dateFrom,
                      @Param("dateTo") LocalDate dateTo,
                      @Param("status") String status,
                      @Param("bizNo") String bizNo);

    /**
     * 处理历史（accounting_attempt 逐条追加历史，完整 remark）。
     */
    List<Map<String, Object>> selectAttempts(@Param("targetRecordId") Long targetRecordId);

    /**
     * 按主键查目标记录整行（详情与穿透校验）。
     */
    Map<String, Object> selectRecordById(@Param("recordId") Long recordId);

    /**
     * 原单穿透至接口行（source_line_id → interface_line → interface_header；
     * E取消 记录穿透 B → 取消接口行）。
     */
    Map<String, Object> selectSourceLine(@Param("sourceLineId") Long sourceLineId);
}
