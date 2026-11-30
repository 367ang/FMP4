package com.fmp.accounting.reporting.infra;

/**
 * 关账检查逐类计数行（对应表 {@code close_check_summary}，每运行每类一行；工单 14）。
 *
 * <p>计数口径（§9.3）：total = 本类扫描的候选对象数；exception = 命中阻断异常数；
 * advisory = 提示项命中数（不计入异常、不阻断通过）；passed = total − exception − advisory。
 */
public class CloseCheckSummaryRow {

    private long runId;
    private String checkType;
    private long total;
    private long passed;
    private long exception;
    private long advisory;

    public long getRunId() {
        return runId;
    }

    public void setRunId(long runId) {
        this.runId = runId;
    }

    public String getCheckType() {
        return checkType;
    }

    public void setCheckType(String checkType) {
        this.checkType = checkType;
    }

    public long getTotal() {
        return total;
    }

    public void setTotal(long total) {
        this.total = total;
    }

    public long getPassed() {
        return passed;
    }

    public void setPassed(long passed) {
        this.passed = passed;
    }

    public long getException() {
        return exception;
    }

    public void setException(long exception) {
        this.exception = exception;
    }

    public long getAdvisory() {
        return advisory;
    }

    public void setAdvisory(long advisory) {
        this.advisory = advisory;
    }
}
