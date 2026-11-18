package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.InterfaceLine;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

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

    long count();
}
