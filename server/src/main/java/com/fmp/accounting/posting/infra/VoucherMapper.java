package com.fmp.accounting.posting.infra;

import com.fmp.accounting.posting.domain.Voucher;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;

/**
 * voucher Mapper（属主：posting）。
 */
@Mapper
public interface VoucherMapper {

    /**
     * 插入凭证头（主键由序列生成，不回填；插入后按全局唯一凭证号重查获取 id）。
     *
     * @return 影响行数（恒为 1）
     */
    int insert(Voucher voucher);

    /**
     * 按全局唯一凭证号查询（插入后获取主键的唯一途径，并发安全）。
     */
    Optional<Voucher> selectByVoucherNo(@Param("voucherNo") String voucherNo);

    /**
     * 按主键查询凭证头。
     */
    Optional<Voucher> selectById(@Param("id") Long id);
}
