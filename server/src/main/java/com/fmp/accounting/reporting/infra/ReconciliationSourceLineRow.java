package com.fmp.accounting.reporting.infra;

/**
 * 来源接口行（只读 SQL 结果，工单 13 跳 A）：{@code interface_line} 行的规范化值
 * {@code line_values}（键 = 接口字段编码 scope=LINE，金额为十进制字符串）与接口编码
 * （原单穿透锚点）。ingestion 属主表，reporting 自有只读 SQL。
 */
public class ReconciliationSourceLineRow {

    private long sourceLineId;

    /** 接口编码（原单穿透锚点） */
    private String interfaceCode;

    /** 行规范化值 JSONB 文本（键为接口字段编码；跳 A 求值输入） */
    private String lineValues;

    public long getSourceLineId() {
        return sourceLineId;
    }

    public void setSourceLineId(long sourceLineId) {
        this.sourceLineId = sourceLineId;
    }

    public String getInterfaceCode() {
        return interfaceCode;
    }

    public void setInterfaceCode(String interfaceCode) {
        this.interfaceCode = interfaceCode;
    }

    public String getLineValues() {
        return lineValues;
    }

    public void setLineValues(String lineValues) {
        this.lineValues = lineValues;
    }
}
