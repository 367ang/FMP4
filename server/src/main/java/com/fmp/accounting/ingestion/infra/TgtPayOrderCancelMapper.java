package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.TgtPayOrderCancel;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 目标层 · 支付订单取消业务扩展 Mapper（tgt_pay_order_cancel，逆向 v2 B 表），
 * 与 target_record 1:1，随控制记录插入。B 表仅插入、无更新语句：数据规则
 * update_existing=false（取消为事实不可更正，显式更正链按规则声明 409 拦截）。
 */
@Mapper
public interface TgtPayOrderCancelMapper {

    int insert(TgtPayOrderCancel payOrderCancel);

    TgtPayOrderCancel findByTargetId(@Param("targetId") Long targetId);

    long count();
}
