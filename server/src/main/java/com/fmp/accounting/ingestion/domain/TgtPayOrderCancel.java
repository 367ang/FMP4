package com.fmp.accounting.ingestion.domain;

import java.time.LocalDate;

/**
 * 目标层 · 支付订单取消业务扩展（对应表 {@code tgt_pay_order_cancel}，逆向账务 v2 B 表，
 * 概要设计 §7.4 / ADR-0006）。
 *
 * <p>与 {@code target_record} 以 {@code target_id} 一对一；最小三字段、无金额列
 * （一期仅全额复制红冲，部分冲销不做不埋点）。{@code order_no} 为冲销事件关联键
 * （B.order_no = A.biz_no）；取消账务落取消发生期间（{@code cancel_date} 与
 * {@code target_record.accounting_date} 同值）。
 */
public class TgtPayOrderCancel {

    private Long targetId;
    private String cancelBizNo;
    private String orderNo;
    private LocalDate cancelDate;

    public Long getTargetId() {
        return targetId;
    }

    public void setTargetId(Long targetId) {
        this.targetId = targetId;
    }

    public String getCancelBizNo() {
        return cancelBizNo;
    }

    public void setCancelBizNo(String cancelBizNo) {
        this.cancelBizNo = cancelBizNo;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public LocalDate getCancelDate() {
        return cancelDate;
    }

    public void setCancelDate(LocalDate cancelDate) {
        this.cancelDate = cancelDate;
    }
}
