package com.fmp.accounting.reporting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * 科目余额表只读 Mapper（工单 03；属主表均为他模块：subject_daily_activity（posting 投影）、
 * subject（masterdata 主数据）——reporting 按模块边界约定用自有只读 SQL 读取，不写他方表）。
 *
 * <p>口径（概要设计 §7.7）：数据只取 {@code subject_daily_activity}（仅有效凭证投影）；
 * 一、二级行 = 末级后代之和——由末级科目沿 {@code parent_id} 向上自连接两级映射到报表层级科目
 * （科目固定三级，不做递归，父级与三级行不重复计算）。
 */
@Mapper
public interface SubjectBalanceReportMapper {

    /**
     * 期间内发生额聚合：报表层级科目 × 币种 × 期间（日/月由 {@code dimension} 决定分组粒度）。
     *
     * @param level       报表科目级别 1/2/3
     * @param subjectCode 科目编码前缀过滤（可空）
     * @param currency    币种过滤（可空）
     * @param dimension   DAY | MONTH
     * @param dateFrom    期间轴起点（含）
     * @param dateTo      期间轴终点（含）
     */
    List<SubjectActivityAggregateRow> selectActivity(@Param("level") int level,
                                                     @Param("subjectCode") String subjectCode,
                                                     @Param("currency") String currency,
                                                     @Param("dimension") String dimension,
                                                     @Param("dateFrom") LocalDate dateFrom,
                                                     @Param("dateTo") LocalDate dateTo);

    /**
     * 期初累计净额：报表层级科目 × 币种在 {@code beforeDate} 之前全部 {@code debit − credit} 之和。
     *
     * @param beforeDate 期间开始日（严格早于该日的发生计入期初）
     */
    List<SubjectOpeningNetRow> selectOpening(@Param("level") int level,
                                             @Param("subjectCode") String subjectCode,
                                             @Param("currency") String currency,
                                             @Param("beforeDate") LocalDate beforeDate);
}
