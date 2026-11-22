package com.fmp.accounting.posting.infra;

import com.fmp.accounting.posting.domain.VoucherFamily;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * voucher_sequence Mapper（属主：posting；概要设计 §6.7 按月编号）。
 */
@Mapper
public interface VoucherSequenceMapper {

    /**
     * 原子分配下一序号：INSERT ... ON CONFLICT DO UPDATE ... RETURNING。
     *
     * <p>键 {@code (tenant_id, sequence_type, accounting_month)} 不存在时从 1 起配；
     * 已存在时 {@code current_value + 1}。单条 SQL 原子完成，应用层无竞态窗口（红线 5）。
     *
     * @return 本凭证获得的序号（≥1，只增不减，号码不复用）
     */
    long allocate(@Param("tenantId") String tenantId,
                  @Param("sequenceType") VoucherFamily sequenceType,
                  @Param("accountingMonth") String accountingMonth);
}
