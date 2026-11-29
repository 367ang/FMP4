/**
 * 报表查询（只读）模块 · 应用服务层：用例编排与事务边界，调用 domain 与其他模块服务。
 *
 * <p>当前结构（工单 03 tracer）：{@code SubjectBalanceReportService} 科目余额表口径编排——
 * 期间解析与范围校验（日 ≤31 天 / 月 ≤12 个连续月）、期间轴推进期初期末、排序与服务端分页。
 *
 * <p>模块职责与表所有权见本模块 README；模块边界由 ArchUnit 测试固化，
 * 禁止跨层反向依赖与跨模块直接更新他方表。
 */
package com.fmp.accounting.reporting.service;
