/**
 * 凭证/账表/对账/关账检查/导出（只读）模块 · 应用服务层：用例编排与事务边界，调用 domain 与其他模块服务。
 *
 * <p>模块职责与表所有权见本模块 README；模块边界由 ArchUnit 测试固化，
 * 禁止跨层反向依赖与跨模块直接更新他方表。
 */
package com.fmp.accounting.reporting.service;
