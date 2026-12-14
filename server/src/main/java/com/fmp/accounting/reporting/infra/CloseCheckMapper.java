package com.fmp.accounting.reporting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 关账检查 Mapper（属主表：close_check_run / close_check_item / close_check_summary /
 * close_check_snapshot 归 reporting；voucher / entry_line / projection_ledger（posting）、
 * target_record（ingestion）为只读事实源——自有只读 SQL，不写他方表，工单 14 / ADR-0007）。
 *
 * <p>六类检查的归期口径见 {@link com.fmp.accounting.reporting.domain.CloseCheckType}：
 * 凭证类按 {@code voucher.accounting_month}、目标记录类按 {@code accounting_date}、
 * 接口行按 {@code received_at} 所在月（ADR-0007：按接收月而非业务月）。
 */
@Mapper
public interface CloseCheckMapper {

    // ---------------------------------------------------------------- run

    /** 插入运行行（创建事务内，batch_id 1:1；requestId 唯一索引兜底并发幂等）。 */
    int insertRun(CloseCheckRunRow run);

    /** 按 requestId 查询（创建幂等：重复提交返回原运行；requestId 为空的请求不查）。 */
    Optional<CloseCheckRunRow> selectRunByRequestId(@Param("requestId") String requestId);

    /** 按 batchId 查询（handler prepare/processItem 运行时定位运行行）。 */
    Optional<CloseCheckRunRow> selectRunByBatchId(@Param("batchId") long batchId);

    /** 按主键查询（详情端点）。 */
    Optional<CloseCheckRunRow> selectRunById(@Param("id") long id);

    /** 历史运行列表（期间范围 + 状态筛选，created_at 倒序，服务端分页）。 */
    List<CloseCheckRunRow> selectRuns(@Param("periodFrom") String periodFrom,
                                      @Param("periodTo") String periodTo,
                                      @Param("status") String status,
                                      @Param("sortField") String sortField,
                                      @Param("sortOrder") String sortOrder,
                                      @Param("offset") long offset,
                                      @Param("limit") int limit);

    /** 历史运行计数（与 selectRuns 同条件）。 */
    long countRuns(@Param("periodFrom") String periodFrom,
                   @Param("periodTo") String periodTo,
                   @Param("status") String status);

    /**
     * 运行状态 CAS 迁移（红线 5）：带前置状态 + row_version 的条件更新，影响行数 0 即失配。
     * prepare：PENDING → RUNNING（写 started_at）；终态：RUNNING → CHECK_PASSED / HAS_EXCEPTIONS / FAILED。
     *
     * @return 影响行数（0 = 前置状态或版本失配）
     */
    int casRunStatus(@Param("id") long id,
                     @Param("fromStatus") String fromStatus,
                     @Param("toStatus") String toStatus,
                     @Param("startedAt") OffsetDateTime startedAt,
                     @Param("finishedAt") OffsetDateTime finishedAt,
                     @Param("expectedRowVersion") long expectedRowVersion);

    // ---------------------------------------------------------------- item / summary

    /** 插入逐项结果行（prepare 一次建六行；重跑幂等：唯一 (run_id, check_type) 兜底）。 */
    int insertItem(@Param("runId") long runId,
                   @Param("checkType") String checkType,
                   @Param("itemKey") String itemKey);

    /** 插入逐类计数行（prepare 一次建六行，计数 0；检查完成时 upsert 覆写）。 */
    int insertSummary(@Param("runId") long runId,
                      @Param("checkType") String checkType);

    /** 按运行取逐项结果（六行）。 */
    List<CloseCheckItemRow> selectItemsByRunId(@Param("runId") long runId);

    /** 按运行与检查类型取单个逐项行（执行器 CAS 前读取状态与 row_version，红线 5）。 */
    Optional<CloseCheckItemRow> selectItem(@Param("runId") long runId, @Param("checkType") String checkType);

    /** 按运行取逐类计数（六行）。 */
    List<CloseCheckSummaryRow> selectSummariesByRunId(@Param("runId") long runId);

    /**
     * 逐项状态 CAS（红线 5）：前置状态 + row_version 条件更新，影响行数 0 即停止
     * （调用方不得继续写后续状态）；置终态时写入命中摘要。
     *
     * @return 影响行数（0 = 前置状态或版本失配）
     */
    int casItemStatus(@Param("runId") long runId,
                      @Param("checkType") String checkType,
                      @Param("fromStatus") String fromStatus,
                      @Param("toStatus") String toStatus,
                      @Param("resultMessage") String resultMessage,
                      @Param("expectedRowVersion") long expectedRowVersion);

    /** 未完成逐项键（selectItemKeys：重跑只补未完成类——PENDING/RUNNING 的 check_type）。 */
    List<String> selectUnfinishedItemKeys(@Param("runId") long runId);

    /** 未完成逐项数（= 0 且共 6 行时，最后一类完成 → 写 run 终态）。 */
    long countUnfinishedItems(@Param("runId") long runId);

    /** 逐类计数 upsert（检查完成时覆写；唯一 (run_id, check_type) 兜底重做）。 */
    int upsertSummary(@Param("runId") long runId,
                      @Param("checkType") String checkType,
                      @Param("total") long total,
                      @Param("passed") long passed,
                      @Param("exception") long exception,
                      @Param("advisory") long advisory);

    // ---------------------------------------------------------------- snapshot

    /** 插入检查快照（prepare 一次写入；重跑幂等：ON CONFLICT DO NOTHING 沿用首份快照）。 */
    int insertSnapshot(@Param("runId") long runId, @Param("contentJson") String contentJson);

    /** 按运行取快照内容（详情端点摘要；未 prepare 时为空）。 */
    Optional<String> selectSnapshotContent(@Param("runId") long runId);

    // ---------------------------------------------------------------- 六类检查只读 SQL（数据源：posting / ingestion 事实表）

    /** 快照统计：期间内凭证数、手工凭证数、目标记录数（accounting_date 归期）与接口行数（received_at 归期）。 */
    CloseCheckStatsRow selectPeriodStats(@Param("month") String month,
                                         @Param("dateFrom") LocalDate dateFrom,
                                         @Param("dateTo") LocalDate dateTo);

    /** UNREVIEWED_VOUCHERS 候选数：期间内手工凭证数。 */
    long countManualVouchers(@Param("month") String month);

    /** UNREVIEWED_VOUCHERS 命中数（准确计数，摘要只取前几条）。 */
    long countUnreviewedVouchers(@Param("month") String month);

    /** UNREVIEWED_VOUCHERS 命中：期间内 review_status=PENDING 的手工凭证。 */
    List<CloseCheckVoucherHitRow> selectUnreviewedVouchers(@Param("month") String month, @Param("limit") int limit);

    /** UNBALANCED_VOUCHERS 候选数：期间内非回滚凭证 × 币种组合数。 */
    long countVoucherCurrencyPairs(@Param("month") String month);

    /** UNBALANCED_VOUCHERS 命中数（准确计数）。 */
    long countUnbalancedVouchers(@Param("month") String month);

    /** UNBALANCED_VOUCHERS 命中：期间内有效凭证按凭证 × 币种借方合计 ≠ 贷方合计（触发器兜底下正常不出现）。 */
    List<CloseCheckVoucherHitRow> selectUnbalancedVouchers(@Param("month") String month, @Param("limit") int limit);

    /** ROLLBACK_PROJECTION_MISMATCH 候选数：期间内已回滚凭证数。 */
    long countRolledBackVouchers(@Param("month") String month);

    /** ROLLBACK_PROJECTION_MISMATCH 命中数（准确计数）。 */
    long countRollbackProjectionMismatch(@Param("month") String month);

    /** ROLLBACK_PROJECTION_MISMATCH 命中：已回滚凭证在投影台账中无 REVERSE 反向冲减行（投影反向冲减未完成）。 */
    List<CloseCheckVoucherHitRow> selectRollbackProjectionMismatch(@Param("month") String month, @Param("limit") int limit);

    /** 目标记录候选数：accounting_date 落在该月（GENERATED_ERROR_RECORDS 与 UNGENERATED_RECORDS 共用候选域）。 */
    long countTargetRecordsInPeriod(@Param("dateFrom") LocalDate dateFrom, @Param("dateTo") LocalDate dateTo);

    /** GENERATED_ERROR_RECORDS 命中数（准确计数）。 */
    long countGeneratedErrorRecords(@Param("dateFrom") LocalDate dateFrom, @Param("dateTo") LocalDate dateTo);

    /** GENERATED_ERROR_RECORDS 命中：accounting_status=GENERATED_ERROR 且 accounting_date 落在该月。 */
    List<CloseCheckTargetHitRow> selectGeneratedErrorRecords(@Param("dateFrom") LocalDate dateFrom,
                                                             @Param("dateTo") LocalDate dateTo,
                                                             @Param("limit") int limit);

    /** UNGENERATED_RECORDS 命中数（提示项，准确计数）。 */
    long countUngeneratedRecords(@Param("dateFrom") LocalDate dateFrom, @Param("dateTo") LocalDate dateTo);

    /** UNGENERATED_RECORDS 命中：accounting_status=NEW 且 accounting_date 落在该月（提示项）。 */
    List<CloseCheckTargetHitRow> selectUngeneratedRecords(@Param("dateFrom") LocalDate dateFrom,
                                                          @Param("dateTo") LocalDate dateTo,
                                                          @Param("limit") int limit);

    /** INTERFACE_FAILED_LINES 候选数：received_at 落在该月的接口行数。 */
    long countInterfaceLinesInPeriod(@Param("dateFrom") LocalDate dateFrom, @Param("dateTo") LocalDate dateTo);

    /** INTERFACE_FAILED_LINES 命中数（准确计数）。 */
    long countInterfaceFailedLines(@Param("dateFrom") LocalDate dateFrom, @Param("dateTo") LocalDate dateTo);

    /** INTERFACE_FAILED_LINES 命中：status ∈ {REJECTED, SYNC_FAILED} 且 received_at 落在该月（按接收月归期）。 */
    List<CloseCheckLineHitRow> selectInterfaceFailedLines(@Param("dateFrom") LocalDate dateFrom,
                                                          @Param("dateTo") LocalDate dateTo,
                                                          @Param("limit") int limit);
}
