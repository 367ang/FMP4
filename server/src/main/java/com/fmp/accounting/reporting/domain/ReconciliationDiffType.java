package com.fmp.accounting.reporting.domain;

/**
 * 业财对账差异类型（工单 12 + 13，ADR-0008 / 概要设计 §9.2）。
 *
 * <p>口径约定：
 * <ul>
 *   <li>阻断差异（计入异常、红色展示）：{@link #TARGET_VOUCHER_MISMATCH}（跳 B 不一致）、
 *       {@link #IFACE_TARGET_MISMATCH}（跳 A 不一致）与结构差异（缺凭证、重复有效正向凭证、
 *       红冲互链缺失、币种不一致、借贷不平——正常不出现，出现即账务一致性问题，不被金额相等掩盖）；</li>
 *   <li>提示项（可见、计数、不计入异常、不阻断）：{@link #AMOUNT_RULE_UNSUPPORTED}——无法沿配置比对的金额规则
 *       （值集映射、多段拼接），既不判差异也不判一致；{@link #SAME_PERIOD_REVERSAL_PAIR}——同期红冲对
 *       （正常业务，GLOSSARY「提示项」先例）；{@link #NO_SOURCE_HISTORY}——无目标处理历史行，
 *       跳 A 无法比对（不判差异）；</li>
 *   <li>状态性事实不以差异类型表达：{@code NEW}/ {@code GENERATED_ERROR}/已回滚以状态列呈现，
 *       不得以差异 0 伪装闭环（§9.2-4）。</li>
 * </ul>
 */
public enum ReconciliationDiffType {

    /** 目标列值与分录金额（跳 B）不一致——发生核对阻断差异 */
    TARGET_VOUCHER_MISMATCH,

    /** 接口行值与目标列值（跳 A）不一致——发生核对阻断差异（工单 13） */
    IFACE_TARGET_MISMATCH,

    /** 无法沿配置比对的金额规则（MAPPING / 多段拼接）——提示项，不计异常 */
    AMOUNT_RULE_UNSUPPORTED,

    /** 同期红冲对：同一目标记录同一会计月内正向凭证与有效冲销凭证并存（净额 0）——提示项（工单 13） */
    SAME_PERIOD_REVERSAL_PAIR,

    /** 无目标处理历史行（target_record_history 无 INSERT 行）：跳 A 无规则版本可比对——提示项（工单 13） */
    NO_SOURCE_HISTORY,

    /** 缺凭证：accounting_status=GENERATED 但无有效正向凭证（正常不可能，出现即标注差异） */
    MISSING_VOUCHER,

    /** 重复有效正向凭证：同一目标记录存在 >1 张有效正向凭证 */
    DUPLICATE_VOUCHER,

    /** 红冲互链缺失：REVERSAL 凭证的 reversal_of_voucher_id 为空或指向不存在/非有效凭证 */
    REVERSAL_LINK_MISSING,

    /** 币种不一致：分录币种 ≠ 目标行 currency 列 */
    CURRENCY_MISMATCH,

    /** 借贷不平：同凭证同币种借方合计 ≠ 贷方合计 */
    UNBALANCED;

    /** 提示项判定（GLOSSARY「提示项」：可见、计数、不计入异常）——无法沿配置比对的金额规则、
     * 同期红冲对（正常业务）、无处理历史无法比对 */
    public boolean isAdvisory() {
        return this == AMOUNT_RULE_UNSUPPORTED
                || this == SAME_PERIOD_REVERSAL_PAIR
                || this == NO_SOURCE_HISTORY;
    }
}
