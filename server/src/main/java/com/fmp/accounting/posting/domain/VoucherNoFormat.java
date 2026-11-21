package com.fmp.accounting.posting.domain;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * 凭证号格式化（概要设计 §6.7）：{@code SYS-yyyyMM-000001} / {@code MAN-yyyyMM-000001}，
 * 月份取会计日期所在月；序号由 voucher_sequence 原子分配后在此拼装。
 */
public final class VoucherNoFormat {

    /** 会计月份 yyyyMM（字典序 = 时间序） */
    private static final DateTimeFormatter MONTH_FORMAT = DateTimeFormatter.ofPattern("yyyyMM");

    private VoucherNoFormat() {
    }

    /**
     * 会计日期所在月（yyyyMM）。
     */
    public static String monthOf(LocalDate accountingDate) {
        return MONTH_FORMAT.format(accountingDate);
    }

    /**
     * 拼装凭证号：族-月份-六位序号（序号超过六位时自然扩展位数，仍保序）。
     */
    public static String format(VoucherFamily family, String accountingMonth, long sequence) {
        return "%s-%s-%06d".formatted(family.name(), accountingMonth, sequence);
    }
}
