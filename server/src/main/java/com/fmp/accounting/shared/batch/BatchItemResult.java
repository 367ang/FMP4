package com.fmp.accounting.shared.batch;

/**
 * 批次单项处理结果（BatchHandler SPI 返回值）：极简两元——成功与否 + 结果消息。
 * 消息承载处理摘要或失败原因（同步行数/成功/失败/首错等），由运行循环写入
 * {@code batch_item.result_message} 作为运行日志（概要设计 §8.1 批次统计口径）。
 *
 * @param success 处理是否成功（false 时批次含失败项，批次终态 FAILED）
 * @param message 结果摘要或失败原因（超长由运行循环按列宽截断）
 */
public record BatchItemResult(boolean success, String message) {

    /** 成功结果快捷构造。 */
    public static BatchItemResult ok(String message) {
        return new BatchItemResult(true, message);
    }

    /** 失败结果快捷构造（message 为失败原因，供重跑定位）。 */
    public static BatchItemResult fail(String message) {
        return new BatchItemResult(false, message);
    }
}
