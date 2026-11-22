package com.fmp.accounting.accounting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 目标记录选数与账务状态 CAS（属主：accounting 的账务处理职责；P4-06）。
 *
 * <p>{@code target_record}/{@code tgt_*} 表属主为 ingestion（创建侧），账务状态列
 * （accounting_status/batch_id/remark）由 P4 账务处理域驱动（V14 列注释、状态机 §6.2~6.4）——
 * 本 Mapper 的 Java 依赖不引入 accounting → ingestion（ArchUnit 白名单不变），SQL 层面
 * 按概要设计状态机执行 CAS。
 *
 * <p>动态视图/列名（{@code baseView}、关联键字段）来自冻结快照 + 白名单/列名格式双重校验
 * （服务层 {@code EventSourceSqlService.targetViews()} 与 {@code ^[a-z_][a-z0-9_]*$}），
 * 不构成注入面（红线 9：禁拼接的是运行期外部输入）。
 */
@Mapper
public interface TargetRecordSelectionMapper {

    /**
     * 模式一选数：NEW + 日期范围 + keyset（target_id 递增），行即逻辑视图行（业务字段可条件过滤）。
     *
     * @param view 逻辑视图名（冻结快照 baseView，服务层已过白名单校验）
     * @return 行数据（列名 → 值；含 target_id/accounting_date/accounting_status 与业务字段）
     */
    List<Map<String, Object>> selectForBatch(@Param("view") String view,
                                             @Param("dateFrom") LocalDate dateFrom,
                                             @Param("dateTo") LocalDate dateTo,
                                             @Param("lastId") Long lastId,
                                             @Param("limit") int limit);

    /**
     * 按目标记录查询关联键字段值（冲销路径：B 侧字段值，动态列来自快照关联键映射）。
     */
    List<Object> selectRelationValue(@Param("view") String view,
                                     @Param("field") String field,
                                     @Param("targetId") Long targetId);

    /**
     * 按 A 侧字段值反查目标记录 id（冲销路径：关联键定位原单，LIMIT 2 供多命中判别）。
     */
    List<Long> selectTargetIdsByRelation(@Param("view") String view,
                                         @Param("field") String field,
                                         @Param("value") String value);

    /**
     * 目标记录账务状态快照（CAS 前置读取）。
     *
     * @return {id, accounting_status, row_version, biz_no, accounting_date}
     */
    Map<String, Object> selectRecordStatus(@Param("targetRecordId") Long targetRecordId);

    /**
     * 按逻辑视图取单条记录整行（正向路径分录取值：SOURCE_FIELD 来源列，动态视图经快照校验）。
     *
     * @return 行数据（列名 → 值）；记录不存在返回 null
     */
    Map<String, Object> selectRecordRow(@Param("view") String view,
                                        @Param("targetId") Long targetId);

    /**
     * 回滚选数（P4-09）：按前置状态集合 + 会计日期范围 + 可选 bizNo（确定性 target_id 升序）。
     *
     * @param view     逻辑视图名（事件最新冻结快照 baseView，服务层格式校验）
     * @param statuses 前置状态集合（ERROR=GENERATED_ERROR；FINANCIAL 正向=GENERATED/REV_GENERATED）
     */
    List<Long> selectForRollback(@Param("view") String view,
                                 @Param("statuses") List<String> statuses,
                                 @Param("dateFrom") LocalDate dateFrom,
                                 @Param("dateTo") LocalDate dateTo,
                                 @Param("bizNo") String bizNo);

    /**
     * 错误回滚 CAS：GENERATED_ERROR → NEW（清 remark/batch_id，处理历史保留，红线 5）。
     */
    int markErrorRolledBack(@Param("targetRecordId") Long targetRecordId,
                            @Param("rowVersion") Integer rowVersion);

    /**
     * 财务回滚 CAS：GENERATED → NEW（目标还原，凭证逻辑失效由 posting 承担）。
     */
    int markFinancialRolledBack(@Param("targetRecordId") Long targetRecordId,
                                @Param("rowVersion") Integer rowVersion);

    /**
     * REVERSAL 联动恢复 CAS：REV_GENERATED → GENERATED + 清空 reversal_date（§6.4 联动分支）。
     */
    int markOriginalRestored(@Param("targetRecordId") Long targetRecordId,
                             @Param("rowVersion") Integer rowVersion);

    /**
     * 账务状态 CAS：NEW → GENERATED + batch_id（正向成功 / 冲销 B 联动，红线 5）。
     */
    int markGenerated(@Param("targetRecordId") Long targetRecordId,
                      @Param("batchId") Long batchId,
                      @Param("rowVersion") Integer rowVersion);

    /**
     * 账务状态 CAS：NEW → GENERATED_ERROR + batch_id + 完整 remark（六失败分支/校验失败，可重试自愈）。
     */
    int markGeneratedError(@Param("targetRecordId") Long targetRecordId,
                           @Param("batchId") Long batchId,
                           @Param("rowVersion") Integer rowVersion,
                           @Param("remark") String remark);
}
