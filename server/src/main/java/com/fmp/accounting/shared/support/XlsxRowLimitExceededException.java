package com.fmp.accounting.shared.support;

/**
 * 统一导出行数超限（P5-02）：流式写入行数超过 {@link XlsxStreamer} 构造参数
 * {@code maxRows} 时抛出，调用方（Controller 层）应映射为 HTTP 422 并提示缩小导出范围。
 */
public class XlsxRowLimitExceededException extends RuntimeException {

    private final long maxRows;

    public XlsxRowLimitExceededException(long maxRows) {
        super("导出行数超过上限 " + maxRows + " 行，请缩小查询范围后重试");
        this.maxRows = maxRows;
    }

    /** 允许的最大行数。 */
    public long getMaxRows() {
        return maxRows;
    }
}
