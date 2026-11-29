/**
 * 报表查询（只读）模块 · 基础设施层：MyBatis Mapper、外部客户端等实现细节。
 *
 * <p>当前结构（工单 03 tracer）：{@code SubjectBalanceReportMapper} 科目余额表只读 SQL——
 * 数据源仅 {@code subject_daily_activity}（posting 投影，只含有效凭证）与 {@code subject}（masterdata 主数据），
 * 按模块边界约定以自有只读 SQL 读取他模块属主表，不写他方表；一/二级行由末级科目沿
 * {@code parent_id} 向上自连接两级汇总（科目固定三级，不做递归）。
 *
 * <p>模块职责与表所有权见本模块 README；模块边界由 ArchUnit 测试固化，
 * 禁止跨层反向依赖与跨模块直接更新他方表。
 */
package com.fmp.accounting.reporting.infra;
