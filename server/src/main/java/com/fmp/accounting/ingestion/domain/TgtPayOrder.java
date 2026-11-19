package com.fmp.accounting.ingestion.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 目标层 · 支付订单业务扩展（对应表 {@code tgt_pay_order}，概要设计 §7.4）。
 *
 * <p>与 {@code target_record} 以 {@code target_id} 一对一；金额 {@link BigDecimal}
 * （NUMERIC(28,2)，红线 1：禁止浮点参与账务计算）。
 */
public class TgtPayOrder {

    private Long targetId;
    private LocalDate transDate;
    private BigDecimal amount;
    private String direction;
    /** 币种（V18 补列，filter_field_meta 白名单字段；数据规则可传递） */
    private String currency;

    public Long getTargetId() {
        return targetId;
    }

    public void setTargetId(Long targetId) {
        this.targetId = targetId;
    }

    public LocalDate getTransDate() {
        return transDate;
    }

    public void setTransDate(LocalDate transDate) {
        this.transDate = transDate;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getDirection() {
        return direction;
    }

    public void setDirection(String direction) {
        this.direction = direction;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }
}
