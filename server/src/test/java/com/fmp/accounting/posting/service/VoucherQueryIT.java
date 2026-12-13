package com.fmp.accounting.posting.service;

import com.fmp.accounting.posting.api.VoucherEntryResponse;
import com.fmp.accounting.posting.api.VoucherListResponse;
import com.fmp.accounting.posting.domain.ReversalCommand;
import com.fmp.accounting.shared.api.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 凭证查询链路集成测试（P4-12；§4.2 交互约定 + §9.1 查询口径）：
 * 列表过滤与服务端分页、跨度守卫（31 天）、冲销凭证原凭证穿透双向、分录明细。
 */
class VoucherQueryIT extends AbstractPostingIT {

    @Autowired
    private VoucherQueryService voucherQueryService;
    @Autowired
    private VoucherReversalService reversalService;
    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;

    private LocalDate date(int day) {
        return LocalDate.of(2099, 1, day);
    }

    private long postVoucher(int day) {
        long voucherId = postingService.post(systemDraft(date(day))).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
        return voucherId;
    }

    // ------------------------------------------------------------- 列表（§4.2）

    @Test
    void 凭证列表_筛选与分页() {
        long v1 = postVoucher(5);
        long v2 = postVoucher(10);
        long manual = postingService.post(manualDraft(date(15))).voucherId();

        // 无过滤：全部（含夹具其他凭证，至少 3 张本用例）
        var all = voucherQueryService.page(null, date(1), date(31), null, null, null, null, null, null, 1, 20);
        assertThat(all.total()).isGreaterThanOrEqualTo(3);

        // 按日期过滤（仅 1 月 5 日）
        var byDate = voucherQueryService.page(null, date(5), date(5), null, null, null, null, null, null, 1, 20);
        assertThat(byDate.total()).isGreaterThanOrEqualTo(1);

        // 按来源类型过滤：手工
        var manualOnly = voucherQueryService.page(null, date(1), date(31),
                "MANUAL", null, null, null, null, null, 1, 20);
        assertThat(manualOnly.total()).isGreaterThanOrEqualTo(1);

        // 服务端分页：pageSize=2 第二页不与第一页重叠
        var p1 = voucherQueryService.page(null, date(1), date(31), null, null, null, null, null, null, 1, 2);
        var p2 = voucherQueryService.page(null, date(1), date(31), null, null, null, null, null, null, 2, 2);
        var ids1 = p1.list().stream().map(VoucherListResponse::id).toList();
        var ids2 = p2.list().stream().map(VoucherListResponse::id).toList();
        assertThat(ids1).doesNotContainAnyElementsOf(ids2);
        assertThat(v1).isNotNull();
        assertThat(v2).isNotNull();
        assertThat(manual).isNotNull();
    }

    @Test
    void 凭证列表_跨度超31天拒绝() {
        // 1/1 ~ 2/1 为 32 天跨度（§4.2 最多 31 天）
        assertThatThrownBy(() -> voucherQueryService.page(null, date(1), LocalDate.of(2099, 2, 1),
                null, null, null, null, null, null, 1, 20))
                .isInstanceOf(BizException.class)
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_QUERY_SPAN_TOO_LARGE"));
    }

    @Test
    void 凭证列表_排序白名单升降序与默认序() {
        // 编号序与日期序刻意错开：vA 编号最早、日期最晚（15 日）；vC 编号最晚、日期最早（5 日）
        long vA = postVoucher(15);
        long vB = postVoucher(10);
        long vC = postVoucher(5);

        // 全空 = 默认会计日期倒序（与未引入排序参数前一致：15/10/5 日）
        List<Long> defaultIds = voucherQueryService.page(null, date(1), date(31), null, null, null, null,
                null, null, 1, 20).list().stream().map(VoucherListResponse::id).toList();
        assertThat(defaultIds.indexOf(vA)).isLessThan(defaultIds.indexOf(vC));

        // 凭证号升降序（自动编号定长递增，字典序=数值序，与日期序错开，证明排序确实生效）
        assertThat(voucherQueryService.page(null, date(1), date(31), null, null, null, null,
                "voucherNo", "asc", 1, 20).list().stream().map(VoucherListResponse::id).toList())
                .containsSubsequence(vA, vB, vC);
        assertThat(voucherQueryService.page(null, date(1), date(31), null, null, null, null,
                "voucherNo", "desc", 1, 20).list().stream().map(VoucherListResponse::id).toList())
                .containsSubsequence(vC, vB, vA);

        // 会计日期升序（5 日 vC 在先）/降序（15 日 vA 在先）
        List<Long> dateAscIds = voucherQueryService.page(null, date(1), date(31), null, null, null, null,
                "accountingDate", "asc", 1, 20).list().stream().map(VoucherListResponse::id).toList();
        assertThat(dateAscIds.indexOf(vC)).isLessThan(dateAscIds.indexOf(vA));
        List<Long> dateDescIds = voucherQueryService.page(null, date(1), date(31), null, null, null, null,
                "accountingDate", "desc", 1, 20).list().stream().map(VoucherListResponse::id).toList();
        assertThat(dateDescIds.indexOf(vA)).isLessThan(dateDescIds.indexOf(vC));

        // 来源类型排序（全部 SYSTEM 并列，只断言有序返回）
        assertThat(voucherQueryService.page(null, date(1), date(31), null, null, null, null,
                "sourceType", "asc", 1, 20).list()).isNotEmpty();
    }

    // ------------------------------------------------------------- 冲销穿透（§6.5）

    @Test
    void 冲销凭证原凭证穿透双向() {
        long original = postVoucher(5);
        // 构造有效红冲（经统一「复制取反」服务；目标记录联动跳过——系统凭证无目标记录归属）
        long reversalVoucher = reversalService.reverse(new ReversalCommand(
                original, date(10), "it-core", "rv-" + UUID.randomUUID(), null, null, null))
                .reversalVoucherId();

        // 冲销凭证 → 原凭证
        var reversalDetail = voucherQueryService.detail(reversalVoucher);
        assertThat(reversalDetail.entryKind()).isEqualTo("REVERSAL");
        assertThat(reversalDetail.originalVoucherId()).isEqualTo(original);
        assertThat(reversalDetail.originalVoucherNo()).startsWith("SYS-");

        // 原凭证 → 有效红冲凭证
        var originalDetail = voucherQueryService.detail(original);
        assertThat(originalDetail.reversalStatus()).isEqualTo("REVERSED");
        assertThat(originalDetail.reversalVoucherNo()).isEqualTo(reversalDetail.voucherNo());
    }

    // ------------------------------------------------------------- 分录明细

    @Test
    void 分录明细_科目方向金额() {
        long voucherId = postVoucher(5);
        List<VoucherEntryResponse> entries = voucherQueryService.entries(voucherId);
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).direction()).isEqualTo("DEBIT");
        assertThat(entries.get(1).direction()).isEqualTo("CREDIT");
        assertThat(new BigDecimal(entries.get(0).amount())).isEqualByComparingTo("100.00");
    }
}
