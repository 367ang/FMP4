package com.fmp.accounting.posting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 凭证查询 Mapper（P4-12 只读；属主：posting）。
 *
 * <p>筛选条件全部来自受控字典值/日期（无自由文本拼接面，红线 9）；
 * 服务端分页 + 确定性排序（会计日期降序、主键降序）。
 */
@Mapper
public interface VoucherQueryMapper {

    /**
     * 凭证列表分页查询（凭证号/日期/来源/三态/冲销标识）。
     *
     * @return 行数据（列名 → 值）
     */
    List<Map<String, Object>> selectPage(@Param("voucherNo") String voucherNo,
                                         @Param("dateFrom") LocalDate dateFrom,
                                         @Param("dateTo") LocalDate dateTo,
                                         @Param("sourceType") String sourceType,
                                         @Param("entryKind") String entryKind,
                                         @Param("reviewStatus") String reviewStatus,
                                         @Param("effectiveStatus") String effectiveStatus,
                                         @Param("offset") int offset,
                                         @Param("limit") int limit);

    /**
     * 凭证列表计数（同筛选条件）。
     */
    long countPage(@Param("voucherNo") String voucherNo,
                   @Param("dateFrom") LocalDate dateFrom,
                   @Param("dateTo") LocalDate dateTo,
                   @Param("sourceType") String sourceType,
                   @Param("entryKind") String entryKind,
                   @Param("reviewStatus") String reviewStatus,
                   @Param("effectiveStatus") String effectiveStatus);

    /**
     * 凭证扩展列（P4-11：reject_reason / voucher_template_id，详情回填）。
     */
    Map<String, Object> selectExtras(@Param("voucherId") Long voucherId);

    /**
     * 原凭证的有效红冲凭证号（冲销凭证「原凭证」穿透的反向展示，§6.5）。
     */
    String selectActiveReversalVoucherNo(@Param("voucherId") Long voucherId);
}
