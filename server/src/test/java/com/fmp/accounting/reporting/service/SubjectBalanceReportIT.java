package com.fmp.accounting.reporting.service;

import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryKind;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherFamily;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.posting.service.VoucherPostingService;
import com.fmp.accounting.reporting.api.SubjectBalanceRow;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 科目余额表勾稽集成测试（工单 03，S1 HTTP 口径 + S3 posting 写服务夹具种数）。
 *
 * <p>勾稽断言（规格「报表勾稽」）：Σ三级行 = 父级行；期初 + 借 − 贷 = 期末；月行 = Σ日行；
 * 晚到历史数据与跨月红冲后期初期末正确；未复核/已回滚凭证不出现；币种分行；
 * level/subjectCode 过滤；范围上限拒绝（日 >31 天、月 >12 个连续月、颠倒）。
 *
 * <p>夹具：随机前缀编码造 一级→二级→三级 科目链，经 posting 写服务种凭证并投影
 * （数据只经 {@code subject_daily_activity} 有效凭证投影进入报表）。
 */
class SubjectBalanceReportIT extends AbstractPostingIT {

    /** 专用测试期间（远离业务期间，2099-01 / 2099-02 两月，跨月红冲用） */
    private static final LocalDate JAN_DATE = LocalDate.of(2099, 1, 15);
    private static final LocalDate JAN_DATE_2 = LocalDate.of(2099, 1, 20);
    private static final LocalDate FEB_DATE = LocalDate.of(2099, 2, 10);
    private static final LocalDate DEC_DATE = LocalDate.of(2098, 12, 15);

    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private ProjectionService projectionService;
    @Autowired
    private SubjectBalanceReportService service;

    // ------------------------------------------------------------- 科目链夹具

    /** 随机前缀科目链：一级 → 二级 → 两个末级三级（A 链），另建单链 B 作贷方对侧 */
    private record Chain(String l1Code, String l2Code, String l3a1Code, String l3a2Code) {
    }

    private Chain chain() {
        // 编码为前缀树：三级编码以二级编码为前缀、二级以一级为前缀（subjectCode 前缀过滤口径）
        String base = "RB" + uuid();
        long l1 = insertSubject(base + "2", 1, null);
        long l2 = insertSubject(base + "21", 2, l1);
        long l3a1 = insertSubject(base + "211", 3, l2);
        long l3a2 = insertSubject(base + "212", 3, l2);
        return new Chain(base + "2", base + "21", base + "211", base + "212");
    }

    private long l2IdOf(Chain c) {
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l2Code());
    }

    private long insertSubject(String code, int level, Long parentId) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status, parent_id)
                VALUES (?, '余额表科目', ?, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN', ?)
                """, code, level, parentId);
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, code);
    }

    // ------------------------------------------------------------- 凭证夹具（S3 posting 写服务 + 投影）

    private EntryLineDraft balanceLine(long subjectId, Direction direction, String amount, String currency) {
        return new EntryLineDraft(subjectId, "RB-SNAP", "余额表科目", direction,
                new BigDecimal(amount), currency, targetRecordId(), ruleReleaseId(), null);
    }

    private EntryLineDraft balanceLine(long subjectId, Direction direction, String amount) {
        return balanceLine(subjectId, direction, amount, "CNY");
    }

    /** 系统凭证（NORMAL）落库并投影（dimension 与 entry_daily 无关，科目层按分录科目 × 币种聚合） */
    private long postAndApply(LocalDate date, List<EntryLineDraft> lines) {
        VoucherDraft draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL, date,
                "余额表夹具 " + uuid(), null, null, null, ruleReleaseId(), null, null, OPERATOR, lines);
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", "100.00"));
        return voucherId;
    }

    /** 红冲凭证（负数同向复制取反，跨月日期由调用方指定）落库并投影 */
    private long postReversalAndApply(long originalId, LocalDate reversalDate,
                                      long drSubjectId, long crSubjectId, String amount) {
        VoucherDraft draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.REVERSAL,
                reversalDate, "红冲 " + uuid(), originalId, null, null, ruleReleaseId(), null, null, OPERATOR,
                List.of(balanceLine(drSubjectId, Direction.DEBIT, "-" + amount),
                        balanceLine(crSubjectId, Direction.CREDIT, "-" + amount)));
        long voucherId = postingService.post(draft).voucherId();
        projectionService.apply(voucherId, Map.of("AMT", amount));
        return voucherId;
    }

    /** 手工凭证：PENDING + INACTIVE，不投影（未复核不得进入科目层，红线 2） */
    private long postUnreviewedManual(long subjectId, LocalDate date) {
        VoucherDraft draft = new VoucherDraft(SourceType.MANUAL, VoucherFamily.MAN, EntryKind.NORMAL, date,
                "未复核手工 " + uuid(), null, null, null, null, null, null, OPERATOR,
                List.of(balanceLine(subjectId, Direction.DEBIT, "999.00"),
                        balanceLine(subjectId, Direction.CREDIT, "999.00")));
        return postingService.post(draft).voucherId();
    }

    // ------------------------------------------------------------- 查询辅助

    private List<SubjectBalanceRow> monthRows(int level, String from, String to,
                                              String subjectCode, String currency) {
        PageResponse<SubjectBalanceRow> page = service.page("MONTH", from, to, level, subjectCode, currency, 1, 200);
        return page.list();
    }

    private List<SubjectBalanceRow> dayRows(int level, String from, String to) {
        return service.page("DAY", from, to, level, null, null, 1, 200).list();
    }

    private static SubjectBalanceRow byPeriod(List<SubjectBalanceRow> rows, String period, String currency) {
        return rows.stream()
                .filter(r -> period.equals(r.period()) && currency.equals(r.currency()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少期间 " + period + " " + currency + " 行"));
    }

    private static BigDecimal signed(SubjectBalanceRow row, boolean opening) {
        String direction = opening ? row.openingDirection() : row.closingDirection();
        String amount = opening ? row.openingAmount() : row.closingAmount();
        return switch (direction) {
            case "DEBIT" -> new BigDecimal(amount);
            case "CREDIT" -> new BigDecimal(amount).negate();
            default -> BigDecimal.ZERO;
        };
    }

    // ------------------------------------------------------------- 勾稽断言

    @Test
    void 三级行之和等于父级行_一二级汇总不重复计算() {
        Chain c = chain();
        long l1Id = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l1Code());
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3a2 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a2Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "100.00"), balanceLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a2, Direction.DEBIT, "50.00"), balanceLine(l3b, Direction.CREDIT, "50.00")));

        List<SubjectBalanceRow> level3 = monthRows(3, "2099-01", "2099-01", null, null);
        // l2 子树内全部三级行（含贷方对侧科目）
        List<SubjectBalanceRow> subtree3 = level3.stream()
                .filter(r -> List.of(l3a1, l3a2, l3b).contains(r.subjectId()))
                .toList();
        BigDecimal l3DebitSum = subtree3.stream().map(r -> new BigDecimal(r.debitAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal l3CreditSum = subtree3.stream().map(r -> new BigDecimal(r.creditAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal l3ClosingSum = subtree3.stream().map(r -> signed(r, false))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<SubjectBalanceRow> level2 = monthRows(2, "2099-01", "2099-01", null, null);
        SubjectBalanceRow l2Row = level2.stream()
                .filter(r -> r.subjectCode().equals(c.l2Code()))
                .findFirst().orElseThrow();

        // Σ三级行 = 二级行（借 100 + 50 = 150、贷 150；期末净额同源一致，父级不重复计算）
        assertThat(l3DebitSum).isEqualByComparingTo(new BigDecimal(l2Row.debitAmount()));
        assertThat(l3CreditSum).isEqualByComparingTo(new BigDecimal(l2Row.creditAmount()));
        assertThat(l3ClosingSum).isEqualByComparingTo(signed(l2Row, false));
        // 两个借方末级科目合计 150（二级行 = 末级后代之和）
        assertThat(subtree3.stream().filter(r -> List.of(l3a1, l3a2).contains(r.subjectId()))
                .map(r -> new BigDecimal(r.debitAmount())).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("150.00");
        // 一级行 = 二级行（同子树）
        List<SubjectBalanceRow> level1 = monthRows(1, "2099-01", "2099-01", null, null);
        SubjectBalanceRow l1Row = level1.stream()
                .filter(r -> r.subjectId().equals(l1Id))
                .findFirst().orElseThrow();
        assertThat(new BigDecimal(l1Row.debitAmount())).isEqualByComparingTo(l2Row.debitAmount());
        assertThat(l1Row.parentCode()).isNull();
        assertThat(l1Row.rootCode()).isEqualTo(c.l1Code());
        // 三级行带所属一、二级
        SubjectBalanceRow l3Row = level3.stream()
                .filter(r -> r.subjectCode().equals(c.l3a1Code()))
                .findFirst().orElseThrow();
        assertThat(l3Row.parentCode()).isEqualTo(c.l2Code());
        assertThat(l3Row.rootCode()).isEqualTo(c.l1Code());
        assertThat(l3Row.level()).isEqualTo(3);
    }

    @Test
    void 期初加借减贷等于期末_方向由净额推导() {
        Chain c = chain();
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "300.00"), balanceLine(l3b, Direction.CREDIT, "300.00")));

        SubjectBalanceRow row = byPeriod(monthRows(3, "2099-01", "2099-01", c.l3a1Code(), null), "2099-01", "CNY");
        assertThat(row.openingDirection()).isEqualTo("ZERO");
        assertThat(new BigDecimal(row.openingAmount())).isEqualByComparingTo("0");
        assertThat(row.debitAmount()).isEqualTo("300.00");
        assertThat(row.creditAmount()).isEqualTo("0.00");
        assertThat(row.closingDirection()).isEqualTo("DEBIT");
        assertThat(row.closingAmount()).isEqualTo("300.00");

        // 贷方科目：净额为负 → 期末方向为贷、金额为绝对值
        SubjectBalanceRow creditRow = byPeriod(monthRows(3, "2099-01", "2099-01", c.l1Code() + "91", null),
                "2099-01", "CNY");
        assertThat(creditRow.closingDirection()).isEqualTo("CREDIT");
        assertThat(new BigDecimal(creditRow.closingAmount())).isEqualByComparingTo("300.00");
        // 勾稽恒等式：期初 + 借 − 贷 = 期末（按方向符号化后逐行验证）
        assertThat(signed(creditRow, true)
                .add(new BigDecimal(creditRow.debitAmount()))
                .subtract(new BigDecimal(creditRow.creditAmount())))
                .isEqualByComparingTo(signed(creditRow, false));
    }

    @Test
    void 月行等于日行之和_日月同源() {
        Chain c = chain();
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "100.00"), balanceLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(JAN_DATE_2, List.of(balanceLine(l3a1, Direction.DEBIT, "50.00"), balanceLine(l3b, Direction.CREDIT, "50.00")));

        // 月行 = 两日发生额之和
        SubjectBalanceRow monthRow = byPeriod(monthRows(3, "2099-01", "2099-01", c.l3a1Code(), null), "2099-01", "CNY");
        assertThat(new BigDecimal(monthRow.debitAmount())).isEqualByComparingTo("150.00");
        assertThat(monthRow.period()).isEqualTo("2099-01");

        // 日行逐日拆分（日维度范围 ≤31 天）：15 日与 20 日有发生，16～19 日零发生但余额非零仍出行
        List<SubjectBalanceRow> dayRows = dayRows(3, "2099-01-15", "2099-01-20");
        List<SubjectBalanceRow> l3a1DayRows = dayRows.stream()
                .filter(r -> r.subjectCode().equals(c.l3a1Code()))
                .toList();
        BigDecimal daySum = l3a1DayRows.stream()
                .map(r -> new BigDecimal(r.debitAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(daySum).isEqualByComparingTo(monthRow.debitAmount());
        assertThat(l3a1DayRows).hasSize(6);
        assertThat(l3a1DayRows.stream().filter(r -> !r.debitAmount().equals("0.00")).count()).isEqualTo(2);
        // 零发生日：期初 = 期末，勾稽恒等式成立
        SubjectBalanceRow zeroDay = l3a1DayRows.stream()
                .filter(r -> r.debitAmount().equals("0.00")).findFirst().orElseThrow();
        assertThat(signed(zeroDay, true)).isEqualByComparingTo(signed(zeroDay, false));
    }

    @Test
    void 晚到历史凭证改变期初与期末_后续期间余额延续() {
        Chain c = chain();
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "300.00"), balanceLine(l3b, Direction.CREDIT, "300.00")));

        // 晚到：补推 2098-12 历史日期凭证（投影落在历史期间）
        postAndApply(DEC_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "80.00"), balanceLine(l3b, Direction.CREDIT, "80.00")));

        // 2099-01 期初含历史累计 80，期末 = 期初 + 本期
        SubjectBalanceRow jan = byPeriod(monthRows(3, "2099-01", "2099-01", c.l3a1Code(), null), "2099-01", "CNY");
        assertThat(jan.openingDirection()).isEqualTo("DEBIT");
        assertThat(new BigDecimal(jan.openingAmount())).isEqualByComparingTo("80.00");
        assertThat(jan.closingAmount()).isEqualTo("380.00");
        assertThat(signed(jan, true).add(new BigDecimal(jan.debitAmount())).subtract(new BigDecimal(jan.creditAmount())))
                .isEqualByComparingTo(signed(jan, false));

        // 2099-02 零发生但余额非零 → 仍出行，期初 = 期末 = 上月期末
        SubjectBalanceRow feb = byPeriod(monthRows(3, "2099-02", "2099-02", c.l3a1Code(), null), "2099-02", "CNY");
        assertThat(feb.debitAmount()).isEqualTo("0.00");
        assertThat(feb.creditAmount()).isEqualTo("0.00");
        assertThat(new BigDecimal(feb.openingAmount())).isEqualByComparingTo("380.00");
        assertThat(new BigDecimal(feb.closingAmount())).isEqualByComparingTo("380.00");
    }

    @Test
    void 跨月红冲_原月与红冲月期初期末正确() {
        Chain c = chain();
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        long original = postAndApply(JAN_DATE,
                List.of(balanceLine(l3a1, Direction.DEBIT, "1000.00"), balanceLine(l3b, Direction.CREDIT, "1000.00")));

        // 跨月红冲：冲销凭证落在 2099-02（负数同向，原月事实零改写）
        postReversalAndApply(original, FEB_DATE, l3a1, l3b, "1000.00");

        SubjectBalanceRow jan = byPeriod(monthRows(3, "2099-01", "2099-01", c.l3a1Code(), null), "2099-01", "CNY");
        assertThat(jan.closingDirection()).isEqualTo("DEBIT");
        assertThat(new BigDecimal(jan.closingAmount())).isEqualByComparingTo("1000.00");

        // 红冲月：期初借 1000、借方发生 -1000、期末 0 平
        SubjectBalanceRow feb = byPeriod(monthRows(3, "2099-02", "2099-02", c.l3a1Code(), null), "2099-02", "CNY");
        assertThat(feb.openingDirection()).isEqualTo("DEBIT");
        assertThat(new BigDecimal(feb.openingAmount())).isEqualByComparingTo("1000.00");
        assertThat(new BigDecimal(feb.debitAmount())).isEqualByComparingTo("-1000.00");
        assertThat(feb.closingDirection()).isEqualTo("ZERO");
        assertThat(new BigDecimal(feb.closingAmount())).isEqualByComparingTo("0");
        assertThat(signed(feb, true).add(new BigDecimal(feb.debitAmount())).subtract(new BigDecimal(feb.creditAmount())))
                .isEqualByComparingTo(signed(feb, false));
    }

    @Test
    void 未复核手工凭证与已回滚凭证不进入科目余额表() {
        Chain c = chain();
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        long l3c = insertSubject(c.l1Code() + "92", 3, null);

        // 未复核手工凭证（PENDING + INACTIVE，无投影）
        postUnreviewedManual(l3c, JAN_DATE);
        // 已回滚凭证：正向落库投影后回滚（REVERSE 对称冲减至零）
        long rolledBack = postAndApply(JAN_DATE,
                List.of(balanceLine(l3a1, Direction.DEBIT, "700.00"), balanceLine(l3b, Direction.CREDIT, "700.00")));
        jdbc.update("UPDATE voucher SET effective_status = 'ROLLED_BACK' WHERE id = ?", rolledBack);
        projectionService.reverse(rolledBack, Map.of("AMT", "700.00"));

        List<SubjectBalanceRow> rows = monthRows(3, "2099-01", "2099-01", c.l1Code(), null);
        // 链内仅剩余额为零的事实——无任何行出现（未复核 999 与已回滚 700 均不可见）
        assertThat(rows).isEmpty();
    }

    @Test
    void 按币种分行_一期不折算() {
        Chain c = chain();
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "100.00"), balanceLine(l3b, Direction.CREDIT, "100.00")));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "200.00", "USD"),
                balanceLine(l3b, Direction.CREDIT, "200.00", "USD")));

        List<SubjectBalanceRow> rows = monthRows(3, "2099-01", "2099-01", c.l3a1Code(), null);
        assertThat(rows).extracting(SubjectBalanceRow::currency)
                .containsExactlyInAnyOrder("CNY", "USD");
        SubjectBalanceRow usd = rows.stream().filter(r -> r.currency().equals("USD")).findFirst().orElseThrow();
        assertThat(usd.debitAmount()).isEqualTo("200.00");
        SubjectBalanceRow cny = rows.stream().filter(r -> r.currency().equals("CNY")).findFirst().orElseThrow();
        assertThat(cny.debitAmount()).isEqualTo("100.00");

        // 币种过滤
        List<SubjectBalanceRow> filtered = monthRows(3, "2099-01", "2099-01", c.l3a1Code(), "USD");
        assertThat(filtered).hasSize(1);
        assertThat(filtered.get(0).currency()).isEqualTo("USD");
    }

    @Test
    void level与科目编码前缀过滤_选一级即看子树() {
        Chain c = chain();
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "100.00"), balanceLine(l3b, Direction.CREDIT, "100.00")));

        // level=1 + 一级前缀：仅一级行
        List<SubjectBalanceRow> level1 = monthRows(1, "2099-01", "2099-01", c.l1Code(), null);
        assertThat(level1).hasSize(1);
        assertThat(level1.get(0).subjectCode()).isEqualTo(c.l1Code());
        assertThat(level1.get(0).level()).isEqualTo(1);

        // level=2 + 二级前缀：仅二级行（前缀不匹配其它科目）
        List<SubjectBalanceRow> level2 = monthRows(2, "2099-01", "2099-01", c.l2Code(), null);
        assertThat(level2).hasSize(1);
        assertThat(level2.get(0).subjectCode()).isEqualTo(c.l2Code());

        // level=3 + 三级前缀：仅命中末级科目
        List<SubjectBalanceRow> level3 = monthRows(3, "2099-01", "2099-01", c.l3a1Code(), null);
        assertThat(level3).hasSize(1);
        assertThat(level3.get(0).subjectCode()).isEqualTo(c.l3a1Code());

        // 无账科目不出行
        assertThat(monthRows(3, "2099-01", "2099-01", "RB-NO-SUCH", null)).isEmpty();
    }

    // ------------------------------------------------------------- 范围上限与参数校验

    @Test
    void 范围上限与颠倒拒绝() {
        // 日维度 >31 天
        assertThatThrownBy(() -> service.page("DAY", "2099-01-01", "2099-02-01", 3, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_RANGE_TOO_WIDE"));
        // 月维度 >12 个连续月
        assertThatThrownBy(() -> service.page("MONTH", "2099-01", "2100-01", 3, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_RANGE_TOO_WIDE"));
        // 颠倒
        assertThatThrownBy(() -> service.page("MONTH", "2099-02", "2099-01", 3, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_RANGE_REVERSED"));
        assertThatThrownBy(() -> service.page("DAY", "2099-01-31", "2099-01-01", 3, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_RANGE_REVERSED"));
        // 非法格式与非法枚举
        assertThatThrownBy(() -> service.page("DAY", "2099/01/01", "2099-01-31", 3, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_DATE_INVALID"));
        assertThatThrownBy(() -> service.page("MONTH", "209901", "2099-01", 3, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_MONTH_INVALID"));
        assertThatThrownBy(() -> service.page("WEEK", null, null, 3, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_DIMENSION_INVALID"));
        assertThatThrownBy(() -> service.page(null, null, null, 4, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_LEVEL_INVALID"));
        // 恰好在上限内（31 天 / 12 个月）不拒绝
        assertThat(service.page("DAY", "2099-01-01", "2099-01-31", 3, null, null, 1, 20)).isNotNull();
        assertThat(service.page("MONTH", "2099-01", "2099-12", 3, null, null, 1, 20)).isNotNull();
    }

    @Test
    void 期间必填缺失返回400() {
        // B 端第五轮 Q14：删除「缺省填当月」分支，任一端缺失 → 400 REPORT_QUERY_PERIOD_REQUIRED
        assertThatThrownBy(() -> service.page("DAY", null, null, 3, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_QUERY_PERIOD_REQUIRED"));
        assertThatThrownBy(() -> service.page("MONTH", null, null, 3, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_QUERY_PERIOD_REQUIRED"));
        assertThatThrownBy(() -> service.page("MONTH", "2099-01", null, 3, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("REPORT_QUERY_PERIOD_REQUIRED"));
    }

    // ------------------------------------------------------------- 分页

    @Test
    void 服务端分页_排序为科目编码与期间() {
        Chain c = chain();
        long l3a1 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a1Code());
        long l3a2 = jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, c.l3a2Code());
        long l3b = insertSubject(c.l1Code() + "91", 3, l2IdOf(c));
        postAndApply(DEC_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "10.00"), balanceLine(l3b, Direction.CREDIT, "10.00")));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "20.00"), balanceLine(l3b, Direction.CREDIT, "20.00")));
        postAndApply(FEB_DATE, List.of(balanceLine(l3a1, Direction.DEBIT, "30.00"), balanceLine(l3b, Direction.CREDIT, "30.00")));
        postAndApply(JAN_DATE, List.of(balanceLine(l3a2, Direction.DEBIT, "40.00"), balanceLine(l3b, Direction.CREDIT, "40.00")));

        // l3a1 三个期间均有发生 → 3 行；pageSize=2 时第 2 页只剩 2099-02
        PageResponse<SubjectBalanceRow> page1 = service.page("MONTH", "2098-12", "2099-02", 3, c.l3a1Code(), null, 1, 2);
        assertThat(page1.total()).isEqualTo(3);
        assertThat(page1.list()).hasSize(2);
        assertThat(page1.list()).extracting(SubjectBalanceRow::period)
                .containsExactly("2098-12", "2099-01");

        PageResponse<SubjectBalanceRow> page2 = service.page("MONTH", "2098-12", "2099-02", 3, c.l3a1Code(), null, 2, 2);
        assertThat(page2.list()).hasSize(1);
        assertThat(page2.list().get(0).period()).isEqualTo("2099-02");

        // 排序：科目编码在前（l3a1 < l3a2），同科目内期间升序；二编码前缀过滤不带 l3b
        PageResponse<SubjectBalanceRow> both = service.page("MONTH", "2099-01", "2099-01", 3, c.l2Code(), null, 1, 200);
        assertThat(both.total()).isEqualTo(2);
        assertThat(both.list()).extracting(SubjectBalanceRow::subjectCode)
                .containsExactly(c.l3a1Code(), c.l3a2Code());
    }
}
