package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.IngestRequest;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 接入事实 · 请求 Mapper（ingest_request）。
 *
 * <p>防重：{@code (source_system, interface_code, idempotency_key)} 部分唯一索引，
 * ON CONFLICT DO NOTHING 兜底（§8.2 上游请求幂等）。
 */
@Mapper
public interface IngestRequestMapper {

    /**
     * 插入请求（冲突不覆盖）。payload_hash 由服务层显式传入：统一管线（P3-W4-10）下
     * HTTPS 请求体与 Kafka 消息均按原始字节 SHA-256 计算（同源同口径）。
     */
    int insertOnConflictDoNothing(IngestRequest record);

    /**
     * 按请求级幂等键查询（P3-08 HTTPS 幂等四态判定：同键同哈希返回首次结果、异哈希 409；
     * Kafka 合成键 KAFKA|topic|p|o 与 HTTPS 键空间隔离）。
     */
    IngestRequest findByIdempotencyKey(@Param("sourceSystem") String sourceSystem,
                                       @Param("interfaceCode") String interfaceCode,
                                       @Param("idempotencyKey") String idempotencyKey);

    IngestRequest findById(@Param("id") Long id);

    /**
     * 请求级 payload_hash 单列查询（P3-W4-09 目标穿透详情经 来源行→头→请求 回查来源哈希）。
     * 值为接收时服务层按报文原始字节 SHA-256 写入（统一管线后两通道同口径）；
     * 单列查询避免为取哈希拉取大 JSONB payload 全行。
     * （P3-W4-10 曾随旧消费链退役，P3-W4-09 出现第二使用方后恢复。）
     */
    String findPayloadHash(@Param("id") Long id);

    /**
     * 批次分页查询（P3-W4-09 批次列表 /batches）：interfaceCode/status 精确过滤、
     * receivedFrom/receivedTo 为接收日期范围（received_at::date，含两端），
     * 按 received_at 倒序 + id 倒序（同秒稳定）。附加落库行数 line_count
     * （标量子查询，供列表展示），映射进 {@link IngestRequest} 的 {@code lineCount} 瞬态字段。
     */
    List<IngestRequest> selectPage(@Param("interfaceCode") String interfaceCode,
                                   @Param("status") String status,
                                   @Param("receivedFrom") java.time.LocalDate receivedFrom,
                                   @Param("receivedTo") java.time.LocalDate receivedTo,
                                   @Param("sortField") String sortField,
                                   @Param("sortOrder") String sortOrder,
                                   @Param("limit") int limit,
                                   @Param("offset") int offset);

    /** 批次分页总数（过滤条件与 {@link #selectPage} 一致） */
    long countPage(@Param("interfaceCode") String interfaceCode,
                   @Param("status") String status,
                   @Param("receivedFrom") java.time.LocalDate receivedFrom,
                   @Param("receivedTo") java.time.LocalDate receivedTo);

    /**
     * 更新请求处理备注（P3-08：业务级重复行摘要留痕；请求行已存在，同事务直接更新）。
     *
     * @return 影响行数（0 或 1）
     */
    int updateErrorMessage(@Param("id") Long id, @Param("errorMessage") String errorMessage);

    /**
     * 请求同步状态迁移 CAS（P3-07 目标同步批；V21 重跑入口参数化前置状态）：
     * {@code WHERE id = ? AND status = #{fromStatus}} 前置状态条件更新（账务红线第 5 条），
     * 首次同步 fromStatus='VALIDATED'（SYNCED/SYNC_FAILED），失败重跑 fromStatus='SYNC_FAILED'
     * 或补同步 fromStatus='VALIDATED'；error_message 为空时保留既有验证摘要（COALESCE 语义），
     * 非空时以同步摘要覆盖（最新状态说明优先）。影响行数 0 = 请求状态非前置状态（并发/重放），
     * 调用方跳过。
     *
     * @return 影响行数（0 或 1）
     */
    int updateSyncStatus(@Param("id") Long id,
                         @Param("fromStatus") String fromStatus,
                         @Param("status") String status,
                         @Param("errorMessage") String errorMessage);

    /**
     * 首写固定版本集合（V21 红线 4）：首次同步启动时把本次还原的规则快照 releaseId 集合
     * 写入 {@code sync_release_ids}（JSONB 文本）；仅当该列为 NULL 时写入（首写，
     * 重跑读它还原原快照，不覆盖）。
     *
     * @return 影响行数（1=本次首写成功；0=已有集合或并发首写，调用方无需处理）
     */
    int setSyncReleaseIdsIfAbsent(@Param("id") Long id,
                                  @Param("syncReleaseIds") String syncReleaseIds);

    /**
     * 待同步接入批次选数（V21 IngestionSyncBatchHandler.selectItemKeys）：
     * 请求状态 VALIDATED（待同步/规则补同步）或 SYNC_FAILED（同步失败待重试），
     * 且存在未终态行（行状态 VALIDATED=待同步、SYNC_FAILED=同步失败重试）。
     * 按 id 升序（确定性；worker 逐批处理）。
     */
    List<Long> selectSyncPendingIds();

    long count();
}
