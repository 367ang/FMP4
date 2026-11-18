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

    long count();
}
