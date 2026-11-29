/**
 * 报表查询（只读）模块 · 领域层：模块内模型与业务算法，不依赖框架与持久化细节。
 *
 * <p>当前结构（工单 03 tracer）：{@code BalanceDirection} 余额方向纯计算——净额
 * {@code net_change = debit − credit} 为正借、为负贷、为零平（概要设计 §7.7，
 * 展示口径「方向 + 绝对值」）。
 *
 * <p>模块职责与表所有权见本模块 README；模块边界由 ArchUnit 测试固化，
 * 禁止跨层反向依赖与跨模块直接更新他方表。
 */
package com.fmp.accounting.reporting.domain;
