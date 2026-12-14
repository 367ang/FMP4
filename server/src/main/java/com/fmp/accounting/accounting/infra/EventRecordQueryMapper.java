package com.fmp.accounting.accounting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * 事件账务查询 Mapper（P4-12 只读；P5-06 行数据经构造映射收紧为行 record；target_record/
 * interface_line 属主为 ingestion，SQL 层面只读引用——账务处理域驱动账务状态列的既定模式，
 * Java 依赖不引入 ingestion）。
 */
@Mapper
public interface EventRecordQueryMapper {

    /**
     * 事件目标记录分页（target_type + 日期范围 + 可选状态/bizNo，确定性排序）。
     */
    List<EventRecordRow> selectRecordPage(@Param("targetType") String targetType,
                                          @Param("dateFrom") LocalDate dateFrom,
                                          @Param("dateTo") LocalDate dateTo,
                                          @Param("status") String status,
                                          @Param("bizNo") String bizNo,
                                          @Param("sortField") String sortField,
                                          @Param("sortOrder") String sortOrder,
                                          @Param("offset") int offset,
                                          @Param("limit") int limit);

    /**
     * 事件目标记录计数（同筛选条件；分页与导出共用）。
     */
    long countRecords(@Param("targetType") String targetType,
                      @Param("dateFrom") LocalDate dateFrom,
                      @Param("dateTo") LocalDate dateTo,
                      @Param("status") String status,
                      @Param("bizNo") String bizNo);

    /**
     * 事件目标记录导出批次查询（与分页共用 recordWhere 与排序键，按
     * {@code (accounting_date, id)} 降序 keyset 分批，每批语句带超时）。
     *
     * @param keyDate/keyId 上一批末行的排序键（首页传 null，不裁剪）
     */
    List<EventRecordRow> selectExportBatch(@Param("targetType") String targetType,
                                           @Param("dateFrom") LocalDate dateFrom,
                                           @Param("dateTo") LocalDate dateTo,
                                           @Param("status") String status,
                                           @Param("bizNo") String bizNo,
                                           @Param("keyDate") LocalDate keyDate,
                                           @Param("keyId") Long keyId,
                                           @Param("limit") int limit);

    /**
     * 处理历史（accounting_attempt 逐条追加历史，完整 remark）。
     */
    List<EventAttemptRow> selectAttempts(@Param("targetRecordId") Long targetRecordId);

    /**
     * 按主键查目标记录整行（详情与穿透校验）。
     */
    EventRecordRow selectRecordById(@Param("recordId") Long recordId);

    /**
     * 原单穿透至接口行（source_line_id → interface_line → interface_header；
     * E取消 记录穿透 B → 取消接口行）。
     */
    EventSourceLineRow selectSourceLine(@Param("sourceLineId") Long sourceLineId);
}
