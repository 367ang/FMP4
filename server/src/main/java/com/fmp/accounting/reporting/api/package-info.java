/**
 * 报表查询（只读）模块 · REST 端点层：接收请求、参数校验、组装响应，不含业务规则。
 *
 * <p>当前结构（工单 03 tracer）：{@code SubjectBalanceReportController} 科目余额表查询
 * （{@code GET /api/v1/reports/subject-balances}，响应 {@code SubjectBalanceRow} 强类型契约）。
 * 后续随工单扩科目明细账、业财对账、关账检查与导出端点。
 *
 * <p>模块职责与表所有权见本模块 README；模块边界由 ArchUnit 测试固化，
 * 禁止跨层反向依赖与跨模块直接更新他方表。
 */
package com.fmp.accounting.reporting.api;
