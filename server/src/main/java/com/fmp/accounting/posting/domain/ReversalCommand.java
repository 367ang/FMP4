package com.fmp.accounting.posting.domain;

import java.time.LocalDate;

/**
 * 红冲命令——人工红冲与数据驱动冲销的统一入参（ADR-0005：两入口一种凭证事实）。
 *
 * <p>入口差异仅限两点（ADR-0005 条 3）：触发来源与会计日期来源——
 * 人工红冲由操作员输入日期（{@code reversalDate}）；数据驱动取冲销事件目标记录的入账日期
 * （cancel_date），由调用方（执行批，任务包 06/10）组装。
 *
 * @param originalVoucherId     被红冲的原凭证（NORMAL、有效、未冲销）
 * @param reversalDate          红冲会计日期（落红冲/取消事实发生期间，§6.5 条 2）
 * @param operator              操作员/执行批标识（审计）
 * @param requestId             幂等键（审计留痕；防重由「有效红冲唯一」承担，重复红冲 409）
 * @param batchId               数据驱动来源执行批（人工红冲为空）
 * @param reversalEventId       冲销事件 id（数据驱动；人工红冲为空）
 * @param reversalTargetRecordId 冲销凭证归属的目标记录（数据驱动 = 取消记录 B；人工红冲为空时
 *                               头级复制原凭证的目标记录，§6.5 条 5）
 */
public record ReversalCommand(
        Long originalVoucherId,
        LocalDate reversalDate,
        String operator,
        String requestId,
        Long batchId,
        Long reversalEventId,
        Long reversalTargetRecordId) {
}
