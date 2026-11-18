package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.InterfaceHeader;
import org.apache.ibatis.annotations.Mapper;

/** 接入事实 · 业务头 Mapper（interface_header），随请求插入，无独立防重。 */
@Mapper
public interface InterfaceHeaderMapper {

    int insert(InterfaceHeader header);

    long count();
}
