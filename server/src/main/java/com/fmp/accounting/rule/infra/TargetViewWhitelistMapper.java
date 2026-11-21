package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.ViewColumn;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 目标层逻辑视图清单 Mapper（P4-01BE：受限 SQL 表白名单的元数据来源）。
 *
 * <p>白名单口径（概要设计 §5.4-2）：目标层 {@code v_tgt_*} 逻辑视图——从库元数据
 * {@code pg_views} 动态读取 public schema 下 {@code v_tgt_} 前缀视图名，
 * 与只读账号的授权范围（V24 GRANT SELECT）一致；基表与跨模块表不在清单内。
 */
@Mapper
public interface TargetViewWhitelistMapper {

    /**
     * 查询目标层全部逻辑视图名（public schema、v_tgt_ 前缀，按名称升序）。
     */
    List<String> selectTargetViews();

    /**
     * 查询单个逻辑视图的列清单（information_schema.columns，按列定义序）；
     * 会计事件账务字段映射与冲销事件关联键的存在性/类型相容校验依据（P4-02BE）。
     */
    java.util.List<com.fmp.accounting.rule.domain.ViewColumn> selectViewColumns(
            @org.apache.ibatis.annotations.Param("viewName") String viewName);
}
