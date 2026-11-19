package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.InterfaceHeader;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 接入事实 · 业务头 Mapper（interface_header），随请求插入，无独立防重。 */
@Mapper
public interface InterfaceHeaderMapper {

    int insert(InterfaceHeader header);

    /** 按请求查头（一行请求一行头；P3-05 批次查询承载头验证结构化明细）。 */
    InterfaceHeader findByRequestId(@Param("requestId") Long requestId);

    long count();
}
