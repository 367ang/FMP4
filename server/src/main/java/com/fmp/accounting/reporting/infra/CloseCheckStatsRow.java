package com.fmp.accounting.reporting.infra;

/**
 * 关账检查快照统计行（只读 SQL 结果，工单 14）：prepare 时一次写入
 * {@code close_check_snapshot.content_json} 的检查输入摘要——该期间的凭证数、
 * 手工凭证数、目标记录数与接口行数（ADR-0007：快照不可变，重新检查产生新快照）。
 */
public class CloseCheckStatsRow {

    private long voucherCount;
    private long manualVoucherCount;
    private long targetRecordCount;
    private long interfaceLineCount;

    public long getVoucherCount() {
        return voucherCount;
    }

    public void setVoucherCount(long voucherCount) {
        this.voucherCount = voucherCount;
    }

    public long getManualVoucherCount() {
        return manualVoucherCount;
    }

    public void setManualVoucherCount(long manualVoucherCount) {
        this.manualVoucherCount = manualVoucherCount;
    }

    public long getTargetRecordCount() {
        return targetRecordCount;
    }

    public void setTargetRecordCount(long targetRecordCount) {
        this.targetRecordCount = targetRecordCount;
    }

    public long getInterfaceLineCount() {
        return interfaceLineCount;
    }

    public void setInterfaceLineCount(long interfaceLineCount) {
        this.interfaceLineCount = interfaceLineCount;
    }
}
