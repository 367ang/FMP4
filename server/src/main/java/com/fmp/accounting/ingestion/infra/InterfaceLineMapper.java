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

    InterfaceLine findByInterfaceAndKey(@Param("interfaceCode") String interfaceCode,
                                        @Param("sourceRecordKey") String sourceRecordKey);

    /**
     * 按请求查询全部记录行（P3-08 批次查询：join interface_header.request_id，line_no 升序）。
     */
    List<InterfaceLine> selectByRequestId(@Param("requestId") Long requestId);

    /**
     * 分页查询记录行（P3-05 错误查询 /interface-lines）：batchId 经头表 request_id 关联、
     * status 可选过滤（落库行仅 VALIDATED/REJECTED），id 升序（插入顺序 = 批次 + 行序）。
     */
    List<InterfaceLine> selectPage(@Param("batchId") Long batchId, @Param("status") String status,
                                   @Param("limit") int limit, @Param("offset") int offset);

    /** 分页总数（过滤条件与 {@link #selectPage} 一致） */
    long countPage(@Param("batchId") Long batchId, @Param("status") String status);

    long count();
}
