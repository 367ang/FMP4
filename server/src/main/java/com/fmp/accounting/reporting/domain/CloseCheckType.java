package com.fmp.accounting.reporting.domain;

/**
 * 关账检查六类检查类型（工单 14，ADR-0007：六类检查作为批次项，每类一个批次项一个事务）。
 *
 * <p>归期口径：
 * <ul>
 *   <li>凭证类（UNREVIEWED_VOUCHERS / UNBALANCED_VOUCHERS / ROLLBACK_PROJECTION_MISMATCH）
 *       按凭证 {@code accounting_month} 归期；</li>
 *   <li>目标记录类（GENERATED_ERROR_RECORDS / UNGENERATED_RECORDS）按
 *       {@code target_record.accounting_date} 归期；</li>
 *   <li>接口行（INTERFACE_FAILED_LINES）按接收时间 {@code received_at} 所在月归期
 *       （ADR-0007：不引入接口账务日期字段配置，账务日期无效的记录也有明确期间归属）。</li>
 * </ul>
 *
 * <p>提示项口径：{@link #UNGENERATED_RECORDS} 为提示项——月末未生成允许次日补，
 * 命中计入 {@code advisory}、不计入异常、不阻断通过（GLOSSARY「提示项」；
 * run 终态仅由阻断异常决定）。
 */
public enum CloseCheckType {

    /** 未复核手工凭证：期间内 review_status=PENDING 的手工凭证清单（阻断）。 */
    UNREVIEWED_VOUCHERS(false),

    /** 借贷不平凭证：期间内有效凭证按凭证 × 币种借方合计 ≠ 贷方合计（阻断；数据库触发器兜底下正常不出现，出现即 S1，检查保留）。 */
    UNBALANCED_VOUCHERS(false),

    /** 回滚投影不一致：期间内已回滚凭证在投影台账中无 REVERSE 反向冲减行（投影反向冲减未完成，阻断）。 */
    ROLLBACK_PROJECTION_MISMATCH(false),

    /** 生成失败记录：accounting_status=GENERATED_ERROR 且 accounting_date 落在该月（阻断）。 */
    GENERATED_ERROR_RECORDS(false),

    /** 接口失败行：interface_line.status ∈ {REJECTED, SYNC_FAILED} 且 received_at 落在该月（阻断，按接收月归期）。 */
    INTERFACE_FAILED_LINES(false),

    /** 未生成记录：accounting_status=NEW 且 accounting_date 落在该月（提示项——月末未生成允许次日补，命中不阻断通过）。 */
    UNGENERATED_RECORDS(true);

    private final boolean advisory;

    CloseCheckType(boolean advisory) {
        this.advisory = advisory;
    }

    /** 是否提示项（命中不计入异常、不阻断通过）。 */
    public boolean isAdvisory() {
        return advisory;
    }

    /**
     * 命中时逐项状态：提示项命中仍为 PASSED（GLOSSARY「提示项」不计入异常），
     * 阻断类命中为 EXCEPTION。
     */
    public String hitItemStatus() {
        return advisory ? "PASSED" : "EXCEPTION";
    }

    /** 批次项键（BatchHandler.selectItemKeys 返回值，与 check_type 同值）。 */
    public String itemKey() {
        return name();
    }
}
