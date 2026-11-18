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

    int insertOnConflictDoNothing(IngestRequest record);

    /** 请求报文哈希（sha256(jsonb 规范文本)，与迁移同源同表达式；供目标层 source_payload_hash 复用） */
    String findPayloadHash(@Param("id") Long id);

    IngestRequest findById(@Param("id") Long id);

    long count();
}
