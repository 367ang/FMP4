package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.TgtPayOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 目标层 · 支付订单业务扩展 Mapper（tgt_pay_order），与 target_record 1:1，随控制记录插入。 */
@Mapper
public interface TgtPayOrderMapper {

    int insert(TgtPayOrder payOrder);

    TgtPayOrder findByTargetId(@Param("targetId") Long targetId);

    long count();
}
