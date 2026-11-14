package com.fmp.accounting.masterdata.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 有效期重叠纯函数单测（P2-09 防御逻辑）：半开区间 {@code [from,to)} 有交集即冲突。
 * 单表模型（同 code 仅一行）下不接业务路径，留作未来版本线场景复用。
 */
class VoucherTemplatePeriodOverlapTest {

    private static LocalDate d(String value) {
        return LocalDate.parse(value);
    }

    @Test
    void 区间有交集返回true() {
        assertThat(VoucherTemplateService.isPeriodOverlap(
                d("2026-01-01"), d("2026-06-01"), d("2026-03-01"), d("2026-09-01")))
                .isTrue();
    }

    @Test
    void 区间首尾相接不相交返回false() {
        // [2026-01-01, 2026-06-01) 与 [2026-06-01, ...) 为半开区间，不重叠
        assertThat(VoucherTemplateService.isPeriodOverlap(
                d("2026-01-01"), d("2026-06-01"), d("2026-06-01"), d("2026-12-31")))
                .isFalse();
    }

    @Test
    void 空失效日视为长期有效并参与重叠() {
        // [2026-01-01, ∞) 与 [2026-03-01, 2026-09-01) 有交集
        assertThat(VoucherTemplateService.isPeriodOverlap(
                d("2026-01-01"), null, d("2026-03-01"), d("2026-09-01")))
                .isTrue();
    }

    @Test
    void 两个长期有效区间重叠() {
        assertThat(VoucherTemplateService.isPeriodOverlap(
                d("2026-01-01"), null, d("2026-02-01"), null))
                .isTrue();
    }

    @Test
    void 完全分离区间不重叠() {
        assertThat(VoucherTemplateService.isPeriodOverlap(
                d("2026-01-01"), d("2026-03-01"), d("2026-06-01"), d("2026-09-01")))
                .isFalse();
    }

    @Test
    void 起始为空不参与重叠判定() {
        assertThat(VoucherTemplateService.isPeriodOverlap(
                null, d("2026-06-01"), d("2026-03-01"), d("2026-09-01")))
                .isFalse();
    }
}
