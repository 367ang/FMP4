package com.fmp.accounting.reporting.infra;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 对账锚点行（只读 SQL 结果，工单 12 + 13）：目标记录 + 目标表金额/币种列 + 该记录全部凭证行
 * （正向/冲销一并取回，结构差异与状态展示在服务层判定）。
 *
 * <p>金额列与币种列取自事件来源视图（{@code v_tgt_<business>}，列名由金额字段规则的
 * {@code sourceField} 推出 = 目标表列；一期 PAY_ORDER 即 {@code amount}/{@code currency}），
 * 沿用 accounting 选数同款「视图名来自冻结快照 + 标识符校验」口径（红线 9）。
 * 跳 A 扩展（工单 13）：来源接口行 ID（{@code target_record.source_line_id}，读取
 * {@code interface_line.line_values} 与原单穿透锚点）与接口编码。
 */
public class ReconciliationAnchorRow {

    private long targetRecordId;
    private String bizNo;
    private LocalDate accountingDate;
    private String accountingStatus;
    private String reversalStatus;
    private String remark;
    private BigDecimal amount;
    private String currency;

    /** 来源接口行 ID（跳 A 读取 line_values 与原单穿透锚点，工单 13） */
    private Long sourceLineId;

    /** 来源接口编码（原单穿透锚点，工单 13） */
    private String interfaceCode;

    /** 凭证行（该目标记录全部相关凭证，未回滚/已回滚均含——状态展示需要） */
    private List<ReconciliationVoucherRow> vouchers = new ArrayList<>();

    public long getTargetRecordId() {
        return targetRecordId;
    }

    public void setTargetRecordId(long targetRecordId) {
        this.targetRecordId = targetRecordId;
    }

    public String getBizNo() {
        return bizNo;
    }

    public void setBizNo(String bizNo) {
        this.bizNo = bizNo;
    }

    public LocalDate getAccountingDate() {
        return accountingDate;
    }

    public void setAccountingDate(LocalDate accountingDate) {
        this.accountingDate = accountingDate;
    }

    public String getAccountingStatus() {
        return accountingStatus;
    }

    public void setAccountingStatus(String accountingStatus) {
        this.accountingStatus = accountingStatus;
    }

    public String getReversalStatus() {
        return reversalStatus;
    }

    public void setReversalStatus(String reversalStatus) {
        this.reversalStatus = reversalStatus;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public Long getSourceLineId() {
        return sourceLineId;
    }

    public void setSourceLineId(Long sourceLineId) {
        this.sourceLineId = sourceLineId;
    }

    public String getInterfaceCode() {
        return interfaceCode;
    }

    public void setInterfaceCode(String interfaceCode) {
        this.interfaceCode = interfaceCode;
    }

    public List<ReconciliationVoucherRow> getVouchers() {
        return vouchers;
    }

    public void setVouchers(List<ReconciliationVoucherRow> vouchers) {
        this.vouchers = vouchers;
    }
}
