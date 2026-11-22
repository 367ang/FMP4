package com.fmp.accounting.shared.batch;

/**
 * 批次发起 SPI（P4-06；概要设计 §8.1、AGENTS.md 批次分层：业务模块经 shared 批处理 SPI 交互，
 * 不直读 {@code batch_job}/{@code batch_item}）。
 *
 * <p>由 {@code job} 模块的 BatchRuntime 实现（Spring 运行时装配）：业务模块（如 accounting
 * 执行批）注入本接口发起批次，编译依赖指向 shared，满足「业务模块不依赖 job」的模块边界；
 * 批次执行仍由 job 的 worker 认领并经 {@link BatchHandler} 回调业务逻辑。
 */
public interface BatchLauncher {

    /**
     * 发起批次（202 语义由调用方 API 层承载）：只创建 PENDING 批次，执行由 worker 认领。
     *
     * @param jobType 任务类型（须有对应 BatchHandler 实现才会被认领处理）
     * @param params  批次参数（JSON 文本，prepare/selectItemKeys/processItem 透传）
     * @param scheduledJobId 调度来源（手工发起为 null）
     * @return batchId（batch_job 主键；业务扩展表按此 1:1 关联）
     */
    long launch(String jobType, String params, Long scheduledJobId);
}
