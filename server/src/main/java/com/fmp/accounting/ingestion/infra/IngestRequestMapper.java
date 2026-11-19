package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.IngestRequest;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 接入事实 · 请求 Mapper（ingest_request）。
 *
 * <p>防重：{@code (source_system, interface_code, idempotency_key)} 部分唯一索引，
 * ON CONFLICT DO NOTHING 兜底（§8.2 上游请求幂等）。
 */
@Mapper
public interface IngestRequestMapper {

    /**
     * 插入请求（冲突不覆盖）。payload_hash 来源双轨：
     * HTTPS 通道由服务端以请求体原始字节 SHA-256 传入（HmacSignatureService.sha256Hex）；
     * Kafka 通道 payloadHash 为空，沿用库端 jsonb 规范文本哈希（与 V14 迁移同源同表达式）。
     */
    int insertOnConflictDoNothing(IngestRequest record);

    /**
     * 按请求级幂等键查询（P3-08 HTTPS 幂等四态判定：同键同哈希返回首次结果、异哈希 409）。
     */
    IngestRequest findByIdempotencyKey(@Param("sourceSystem") String sourceSystem,
                                       @Param("interfaceCode") String interfaceCode,
                                       @Param("idempotencyKey") String idempotencyKey);

    /** 请求报文哈希（sha256(jsonb 规范文本)，与迁移同源同表达式；供目标层 source_payload_hash 复用） */
    String findPayloadHash(@Param("id") Long id);

    IngestRequest findById(@Param("id") Long id);

    /**
     * 更新请求处理备注（P3-08：业务级重复行摘要留痕；请求行已存在，同事务直接更新）。
     *
     * @return 影响行数（0 或 1）
     */
    int updateErrorMessage(@Param("id") Long id, @Param("errorMessage") String errorMessage);

    /**
     * 请求同步状态迁移 CAS（P3-07 目标同步批）：
     * {@code WHERE id = ? AND status = 'VALIDATED'} 前置状态条件更新（账务红线第 5 条），
     * 成功写 status（SYNCED/SYNC_FAILED）；error_message 为空时保留既有验证摘要
     * （COALESCE 语义），非空时以同步摘要覆盖（最新状态说明优先）。
     * 影响行数 0 = 请求状态非 VALIDATED（并发/重放），调用方跳过。
     *
     * @return 影响行数（0 或 1）
     */
    int updateSyncStatus(@Param("id") Long id,
                         @Param("status") String status,
                         @Param("errorMessage") String errorMessage);

    long count();
}
