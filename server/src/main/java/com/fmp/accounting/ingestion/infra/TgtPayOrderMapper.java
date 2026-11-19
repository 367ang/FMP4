package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.TgtPayOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 目标层 · 支付订单业务扩展 Mapper（tgt_pay_order），与 target_record 1:1，随控制记录插入。 */
@Mapper
public interface TgtPayOrderMapper {

    int insert(TgtPayOrder payOrder);

    TgtPayOrder findByTargetId(@Param("targetId") Long targetId);

    /**
     * 条件更新（P3-07 目标同步 update_existing=true 路径）：仅更新 update_flag=true 的
     * {@code tgt_pay_order} 字段（动态 SET，调用方保证至少一个字段参与更新）。
     * 目标状态前置条件（accounting_status='NEW'）已由 {@link TargetRecordMapper#touchIfNewBySourceRecordKey}
     * 的 CAS 在同一事务内判定，本语句按 target_id 直更。
     *
     * @return 影响行数（1 = 更新成功；0 = 扩展行缺失，属数据不一致）
     */
    int updateFieldsByTargetId(@Param("targetId") Long targetId,
                               @Param("transDate") java.time.LocalDate transDate,
                               @Param("amount") java.math.BigDecimal amount,
                               @Param("direction") String direction,
                               @Param("currency") String currency,
                               @Param("updateTransDate") boolean updateTransDate,
                               @Param("updateAmount") boolean updateAmount,
                               @Param("updateDirection") boolean updateDirection,
                               @Param("updateCurrency") boolean updateCurrency);

    long count();
}
