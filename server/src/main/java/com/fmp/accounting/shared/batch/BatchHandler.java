package com.fmp.accounting.shared.batch;

import java.util.List;

/**
 * 批处理业务处理器 SPI（概要设计 §8.1：业务模块经 shared 批处理 SPI 交互，
 * 不直读 {@code batch_job}/{@code batch_item}）。
 *
 * <p>{@code job} 模块的运行循环（认领、租约、并发限制、重跑）按 {@link #jobType()}
 * 从 Spring 容器查找本接口实现并编排执行；业务模块实现本接口提供选数与逐条处理逻辑，
 * 拥有各自的业务扩展表与逐条处理历史。job 只编排，不解释业务字段（模块边界表）。
 *
 * <p>幂等约定（INTERRUPTED 可安全重跑）：
 * <ul>
 *   <li>{@code selectItemKeys} 返回「当前仍需处理」的 item 键集合（已完成者由业务侧状态自然排除）；
 *       同一 item 重复出现在同批次由运行循环经 batch_item.item_key 唯一约束幂等兜底；</li>
 *   <li>{@code processItem} 须可重复执行：重复处理同一 itemKey 不得产生重复业务事实，
 *       重跑沿用执行时固定版本而非回查最新配置（账务红线第 4 条）。</li>
 * </ul>
 */
public interface BatchHandler {

    /** 任务类型标识（batch_job.job_type；调度器按 scheduled_job.job_type 创建批次）。 */
    String jobType();

    /**
     * 批次开始处理前的准备钩子（如写业务扩展批次行）。极简实现可为空操作。
     *
     * @param context 批次上下文（batchId、批次创建时刻、来源计划任务；业务模块不得读 batch_job，
     *                相对日期窗口等以批次创建时刻为基准的解析经此取得）
     * @param params  批次参数（创建批次时给定，JSON 文本）
     */
    void prepare(BatchContext context, String params);

    /**
     * 批次参数校验钩子（工单 11）：计划任务创建/更新与批次创建入口在建批前按 jobType 调用，
     * 非法参数即 400 拒绝——坏参数在配置时被发现，而不是半夜计划运行才失败。
     * 默认不校验（无业务参数约束的 handler 保持空实现）。
     *
     * @param params 批次参数（JSON 文本，可能为 null/空白）
     * @throws com.fmp.accounting.shared.api.BizException 参数非法时抛 400（业务模块自带错误码）
     */
    default void validateParams(String params) {
    }

    /**
     * 选出本批次待处理 item 键（确定性顺序，如按业务主键升序）。
     * 运行循环逐键经 batch_item 幂等声明后调用 {@link #processItem}。
     */
    List<String> selectItemKeys(long batchId, String params);

    /**
     * 处理单个 item。业务失败返回 {@code BatchItemResult(false, 原因)}（不抛异常承载业务失败，
     * 错误原因进入 batch_item.result_message 供运行日志与失败重跑定位）；
     * 抛出异常视为未预期错误，同样被运行循环捕获记为失败项，不影响其他 item 与调度线程。
     */
    BatchItemResult processItem(long batchId, String itemKey, String params);
}
