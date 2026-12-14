package com.fmp.accounting.posting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 凭证查询 Mapper（P4-12 只读；属主：posting；P5-06 行数据经构造映射收紧为 {@link VoucherListRow}）。
 *
 * <p>筛选条件全部来自受控字典值/日期（无自由文本拼接面，红线 9）；
 * 服务端分页 + 确定性排序（会计日期降序、主键降序）。
 */
@Mapper
public interface VoucherQueryMapper {

    /**
     * 凭证列表分页查询（凭证号/日期/来源/三态/冲销标识）。
     */
    List<VoucherListRow> selectPage(@Param("voucherNo") String voucherNo,
                                    @Param("dateFrom") LocalDate dateFrom,
                                    @Param("dateTo") LocalDate dateTo,
                                    @Param("sourceType") String sourceType,
                                    @Param("entryKind") String entryKind,
                                    @Param("reviewStatus") String reviewStatus,
                                    @Param("effectiveStatus") String effectiveStatus,
                                    @Param("sortField") String sortField,
                                    @Param("sortOrder") String sortOrder,
                                    @Param("offset") int offset,
                                    @Param("limit") int limit);

    /**
     * 凭证列表计数（同筛选条件；分页与导出共用）。
     */
    long countPage(@Param("voucherNo") String voucherNo,
                   @Param("dateFrom") LocalDate dateFrom,
                   @Param("dateTo") LocalDate dateTo,
                   @Param("sourceType") String sourceType,
                   @Param("entryKind") String entryKind,
                   @Param("reviewStatus") String reviewStatus,
                   @Param("effectiveStatus") String effectiveStatus);

    /**
     * 凭证列表导出批次查询（与分页共用 pageWhere 与排序键，按
     * {@code (accounting_date, id)} 降序 keyset 分批，每批语句带超时）。
     *
     * @param keyDate/keyId 上一批末行的排序键（首页传 null，不裁剪）
     */
    List<VoucherListRow> selectExportBatch(@Param("voucherNo") String voucherNo,
                                           @Param("dateFrom") LocalDate dateFrom,
                                           @Param("dateTo") LocalDate dateTo,
                                           @Param("sourceType") String sourceType,
                                           @Param("entryKind") String entryKind,
                                           @Param("reviewStatus") String reviewStatus,
                                           @Param("effectiveStatus") String effectiveStatus,
                                           @Param("keyDate") LocalDate keyDate,
                                           @Param("keyId") Long keyId,
                                           @Param("limit") int limit);

    /**
     * 凭证扩展列（P4-11：reject_reason / voucher_template_id，详情回填）。
     */
    Map<String, Object> selectExtras(@Param("voucherId") Long voucherId);

    /**
     * 原凭证的有效红冲凭证号（冲销凭证「原凭证」穿透的反向展示，§6.5）。
     */
    String selectActiveReversalVoucherNo(@Param("voucherId") Long voucherId);
}
