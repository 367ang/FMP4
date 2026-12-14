package com.fmp.accounting.job.service;

import com.fmp.accounting.shared.api.BizException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 任务中心查询口径单元测试（工单 09）：期间必填（缺失 400，B 端第五轮 Q14 收紧）
 * 与跨度 ≤31 天校验（§4.2，保留）。
 */
class JobQuerySupportTest {

    @Test
    void 期间缺失返回JOB_QUERY_PERIOD_REQUIRED() {
        assertThatThrownBy(() -> JobQuerySupport.requireRange(null, null))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("JOB_QUERY_PERIOD_REQUIRED");
                });
        assertThatThrownBy(() -> JobQuerySupport.requireRange(LocalDate.of(2026, 1, 1), null))
                .isInstanceOfSatisfying(BizException.class, e ->
                        assertThat(e.getCode()).isEqualTo("JOB_QUERY_PERIOD_REQUIRED"));
        assertThatThrownBy(() -> JobQuerySupport.requireRange(null, LocalDate.of(2026, 1, 31)))
                .isInstanceOfSatisfying(BizException.class, e ->
                        assertThat(e.getCode()).isEqualTo("JOB_QUERY_PERIOD_REQUIRED"));
    }

    @Test
    void 跨度超31天返回JOB_QUERY_SPAN_TOO_LARGE() {
        assertThatThrownBy(() -> JobQuerySupport.requireRange(
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 1)))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("JOB_QUERY_SPAN_TOO_LARGE");
                });
    }

    @Test
    void 合法区间原样返回() {
        LocalDate from = LocalDate.of(2026, 1, 1);
        LocalDate to = LocalDate.of(2026, 1, 31); // 相差 30 天（含首尾 31 天），合法
        assertThat(JobQuerySupport.requireRange(from, to)).containsExactly(from, to);
    }
}
