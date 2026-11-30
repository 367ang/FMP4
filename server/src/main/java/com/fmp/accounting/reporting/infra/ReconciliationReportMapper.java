package com.fmp.accounting.reporting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * 业财对账只读 Mapper（工单 12；属主表均为他模块：target_record / tgt_*（ingestion）、
 * voucher / entry_line（posting）、rule_release（rule）——reporting 按模块边界约定
 * 用自有只读 SQL 读取，不写他方表）。
 *
 * <p>口径：锚点行 = 事件来源范围内的目标记录（accounting_date 落在范围内，状态全部包含——
 * {@code NEW}/{@code GENERATED_ERROR}/{@code REV_GENERATED} 同样出行，§9.2-4 状态不伪装闭环）。
 * 视图名与金额/币种列名来自冻结快照且经服务层标识符校验（红线 9：表名/列名不拼接外部输入）。
 * 手工凭证（MANUAL，无目标记录）单独查询归「财务自录」来源域行。
 */
@Mapper
public interface ReconciliationReportMapper {

    /**
     * 锚点行分页：事件来源视图（金额/币种列动态来自快照 sourceField），按会计日期、主键倒序。
     *
     * @param view          事件来源视图名（v_tgt_*，来自冻结快照 + 白名单校验）
     * @param amountColumn  金额列（= 金额字段 sourceField）
     * @param bizNo         业务单号精确过滤（可空）
     * @param batchId        生成批次精确过滤（可空，target_record.batch_id）
     * @param status         账务状态过滤（可空：NEW/GENERATED/GENERATED_ERROR/REV_GENERATED）
     * @param dateFrom/dateTo 会计日期范围（含首尾）
     * @param currency      币种过滤（可空）
     * @param offset/limit  分页（合并分页下两路取全量：offset=0、limit=上限）
     */
    List<ReconciliationAnchorRow> selectAnchors(@Param("view") String view,
                                                @Param("amountColumn") String amountColumn,
                                                @Param("dateFrom") LocalDate dateFrom,
                                                @Param("dateTo") LocalDate dateTo,
                                                @Param("bizNo") String bizNo,
                                                @Param("batchId") Long batchId,
                                                @Param("status") String status,
                                                @Param("currency") String currency,
                                                @Param("offset") int offset,
                                                @Param("limit") int limit);

    /** 锚点行计数（合并分页 total 用全量行取数后计，保留本计数作上限预检） */
    long countAnchors(@Param("view") String view,
                      @Param("dateFrom") LocalDate dateFrom,
                      @Param("dateTo") LocalDate dateTo,
                      @Param("bizNo") String bizNo,
                      @Param("batchId") Long batchId,
                      @Param("status") String status,
                      @Param("currency") String currency);

    /**
     * 锚点行关联凭证头：正向凭证按 {@code target_record_id} 关联；冲销凭证（数据驱动）经
     * {@code reversal_of_voucher_id} 反查原凭证的目标记录归集到锚点行。含冲销互链与
     * 规则快照 ID（跳 B 求值依据）。
     *
     * @param targetRecordIds 锚点目标记录主键清单（非空）
     */
    List<ReconciliationVoucherRow> selectVouchers(@Param("targetRecordIds") List<Long> targetRecordIds);

    /** 手工凭证行（财务自录来源域）：范围内 MANUAL 正向凭证（未复核 PENDING+INACTIVE 亦出行展示复核状态） */
    List<ReconciliationVoucherRow> selectManualVouchers(@Param("dateFrom") LocalDate dateFrom,
                                                        @Param("dateTo") LocalDate dateTo,
                                                        @Param("currency") String currency,
                                                        @Param("offset") int offset,
                                                        @Param("limit") int limit);

    /** 手工凭证行计数（合并分页 total 用全量行取数后计，保留本计数作上限预检） */
    long countManualVouchers(@Param("dateFrom") LocalDate dateFrom,
                             @Param("dateTo") LocalDate dateTo,
                             @Param("currency") String currency);

    /**
     * 凭证分录行（跳 B 逐分录比对与借贷合计/币种检查）。
     *
     * @param voucherIds 凭证主键清单（非空）
     */
    List<ReconciliationEntryLineRow> selectEntryLines(@Param("voucherIds") List<Long> voucherIds);

    /** 目标层逻辑视图清单（红线 9 白名单：pg_views 动态读取 v_tgt_ 前缀视图，
     *  与 rule.EventSourceSqlService.targetViews 同源同款只读 SQL——reporting 不依赖 rule，自建副本） */
    List<String> selectTargetViews();

    /** 事件最新冻结快照的 release_id（对账按事件维度，红线 4 不回查当前配置） */
    Long selectLatestReleaseId(@Param("configId") Long configId);

    /** 冻结快照 content_json 文本 */
    String selectContentJson(@Param("releaseId") Long releaseId);

    /** 冻结快照 dependency_json 文本 */
    String selectDependencyJson(@Param("releaseId") Long releaseId);

    /**
     * 跳 A 数据规则版本（工单 13，红线 4 沿冻结版本）：该目标记录最近一次处理历史行
     * （{@code target_record_history}，append-only）的 {@code rule_release_id}——
     * 按任务口径取 created_at 最大的一行（同跳 A 求值语义，INSERT/CORRECTION 皆取最新行）。
     * 无历史行返回 null（调用方标 {@code NO_SOURCE_HISTORY} 提示项）。
     *
     * @param targetRecordIds 锚点目标记录主键清单（非空）
     */
    List<ReconciliationHistoryRow> selectLatestHistories(@Param("targetRecordIds") List<Long> targetRecordIds);

    /**
     * 来源接口行规范化值与接口编码（跳 A 求值输入，工单 13）：
     * {@code interface_line.line_values}（键 = 接口字段编码 scope=LINE）+ interface_code。
     *
     * @param sourceLineIds 来源接口行主键清单（非空）
     */
    List<ReconciliationSourceLineRow> selectSourceLines(@Param("sourceLineIds") List<Long> sourceLineIds);
}
