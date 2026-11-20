package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.InterfaceLine;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 接入事实 · 记录行 Mapper（interface_line）。
 *
 * <p>防重：{@code (interface_code, source_record_key)} 唯一，ON CONFLICT DO NOTHING
 * 兜底（§8.2 业务记录幂等）。
 */
@Mapper
public interface InterfaceLineMapper {

    int insertOnConflictDoNothing(InterfaceLine line);

    /**
     * 按主键查询记录行（P3-W4-08 显式更正定位行）。
     */
    InterfaceLine findById(@Param("id") Long id);

    InterfaceLine findByInterfaceAndKey(@Param("interfaceCode") String interfaceCode,
                                        @Param("sourceRecordKey") String sourceRecordKey);

    /**
     * 行级报文哈希计算（V19，库端表达式单源）：与 interface_line.insertOnConflictDoNothing /
     * V19 回填 / V14 ingest_request.payload_hash 同源同表达式
     * {@code encode(sha256(convert_to(payload::jsonb::text,'UTF8')),'hex')}——
     * 先入 jsonb 规范化再哈希，重推报文键序差异不影响判定。仅哈希计算，不落库。
     */
    String computePayloadHash(@Param("payload") String payload);

    /**
     * 按请求查询全部记录行（P3-08 批次查询：join interface_header.request_id，line_no 升序）。
     */
    List<InterfaceLine> selectByRequestId(@Param("requestId") Long requestId);

    /**
     * 分页查询记录行（P3-05 错误查询 /interface-lines；P3-W4-09 扩展筛选，原参数不变）：
     * batchId 经头表 request_id 关联、status（落库行 VALIDATED/REJECTED/SYNCED/SYNC_FAILED）、
     * interfaceCode 精确、bizNo 精确、keyword 对 biz_no/source_record_key 模糊（POSITION），
     * receivedFrom/receivedTo 为接收日期范围（received_at::date，含两端），
     * id 升序（插入顺序 = 批次 + 行序）。
     */
    List<InterfaceLine> selectPage(@Param("batchId") Long batchId, @Param("status") String status,
                                   @Param("interfaceCode") String interfaceCode, @Param("bizNo") String bizNo,
                                   @Param("keyword") String keyword,
                                   @Param("receivedFrom") java.time.LocalDate receivedFrom,
                                   @Param("receivedTo") java.time.LocalDate receivedTo,
                                   @Param("limit") int limit, @Param("offset") int offset);

    /** 分页总数（过滤条件与 {@link #selectPage} 一致） */
    long countPage(@Param("batchId") Long batchId, @Param("status") String status,
                   @Param("interfaceCode") String interfaceCode, @Param("bizNo") String bizNo,
                   @Param("keyword") String keyword,
                   @Param("receivedFrom") java.time.LocalDate receivedFrom,
                   @Param("receivedTo") java.time.LocalDate receivedTo);

    /**
     * 行同步状态迁移 CAS（P3-07 目标同步）：{@code WHERE id = ? AND status = ?} 前置状态条件更新，
     * 成功写 status/error_message/error_details（账务红线第 5 条）。
     * 影响行数 0 = 前置状态不符（并发迁移），调用方保留现状不覆盖。
     *
     * @return 影响行数（0 或 1）
     */
    int updateSyncStatus(@Param("id") Long id,
                         @Param("fromStatus") String fromStatus,
                         @Param("toStatus") String toStatus,
                         @Param("errorMessage") String errorMessage,
                         @Param("errorDetails") String errorDetails);

    /**
     * 失败行批量重置为待同步（V21 重跑入口）：SYNC_FAILED → VALIDATED 并清空错误承载，
     * 前置状态条件更新（CAS 风格，账务红线第 5 条）——重试即重新执行该行同步链。
     *
     * @return 重置行数
     */
    int resetSyncFailedByRequest(@Param("requestId") Long requestId);

    long count();
}
