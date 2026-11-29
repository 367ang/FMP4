package com.fmp.accounting.reporting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * 科目明细账分录只读 Mapper（工单 05；属主表均为他模块：entry_line / voucher（posting）、
 * subject（masterdata 主数据）——reporting 按模块边界约定用自有只读 SQL 读取，不写他方表）。
 *
 * <p>口径：只取有效凭证（{@code voucher.effective_status = 'EFFECTIVE'}，红线 2——未复核/已回滚
 * 凭证不进入明细账）；科目编码精确匹配（明细账行点击穿透明细，行即三级科目）。
 * 汇总行复用 {@link SubjectBalanceReportMapper}（level=3、MONTH 与余额表三级行同一 SQL）。
 */
@Mapper
public interface SubjectLedgerReportMapper {

    /**
     * 分录行计数：某三级科目某月有效凭证分录数（分页 total，与 {@link #selectEntries} 同条件）。
     *
     * @param subjectCode 三级科目编码（精确匹配）
     * @param dateFrom    月首日（含）
     * @param dateTo      月末日（含）
     * @param currency    币种过滤（可空）
     */
    long countEntries(@Param("subjectCode") String subjectCode,
                      @Param("dateFrom") LocalDate dateFrom,
                      @Param("dateTo") LocalDate dateTo,
                      @Param("currency") String currency);

    /**
     * 分录行分页：某三级科目某月有效凭证的分录（会计日期、凭证号、行号排序）。
     *
     * @param offset 偏移量（从 0 起）
     * @param limit  每页条数
     */
    List<SubjectEntryLineRow> selectEntries(@Param("subjectCode") String subjectCode,
                                            @Param("dateFrom") LocalDate dateFrom,
                                            @Param("dateTo") LocalDate dateTo,
                                            @Param("currency") String currency,
                                            @Param("offset") int offset,
                                            @Param("limit") int limit);
}
