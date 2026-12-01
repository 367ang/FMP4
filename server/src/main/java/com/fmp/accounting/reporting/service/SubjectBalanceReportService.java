package com.fmp.accounting.reporting.service;

import com.fmp.accounting.reporting.api.SubjectBalanceExport;
import com.fmp.accounting.reporting.api.SubjectBalanceRow;
import com.fmp.accounting.reporting.domain.BalanceDirection;
import com.fmp.accounting.reporting.infra.SubjectActivityAggregateRow;
import com.fmp.accounting.reporting.infra.SubjectBalanceReportMapper;
import com.fmp.accounting.reporting.infra.SubjectOpeningNetRow;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.XlsxColumn;
import com.fmp.accounting.shared.support.XlsxExportSupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 科目余额表查询服务（工单 03，概要设计 §7.7/§9.1；工单 04 增导出）。
 *
 * <p>口径：行 = 报表层级科目 × 期间 × 币种；期初 = 期间开始前 {@code debit − credit} 累计净额，
 * 期末 = 期初 + 本期净额；日/月同一来源 {@code subject_daily_activity}（只含有效凭证投影，
 * 天然排除未复核/失败/已回滚）；一/二级行 = 末级后代之和（SQL 自连接，见 Mapper）；
 * 按币种分行、一期不折算；范围内科目 × 币种只要有发生额或余额非零即出行（含零发生但余额非零的期间）。
 *
 * <p>聚合行数量受「日 ≤31 天 / 月 ≤12 个连续月」约束，行组装与分页在服务层内存完成
 * （分页前排序：科目编码、期间），SQL 只负责聚合与过滤；导出与分页共用同一组装口径
 * （行已在内存，无需 keyset 分批，§10.3 导出端点归属）。
 */
@Service
public class SubjectBalanceReportService {

    /** 日维度范围上限（含首尾，§4.2） */
    static final int MAX_DAY_RANGE_DAYS = 31;
    /** 月维度范围上限（含两端，§9.1） */
    static final int MAX_MONTH_RANGE_MONTHS = 12;

    private static final int MAX_PAGE_SIZE = 200;

    /** 科目余额表导出列 = 页面列（科目列输出「编码 名称」；公式前缀转义由 XlsxStreamer 公共件完成） */
    private static final List<XlsxColumn> EXPORT_COLUMNS = List.of(
            XlsxColumn.text("period", "会计期间"),
            XlsxColumn.text("root", "一级科目"),
            XlsxColumn.text("parent", "二级科目"),
            XlsxColumn.text("subject", "三级科目"),
            XlsxColumn.text("currency", "币种"),
            XlsxColumn.text("opening_direction", "期初余额方向"),
            XlsxColumn.decimal("opening_amount", "期初余额"),
            XlsxColumn.decimal("debit_amount", "借方发生"),
            XlsxColumn.decimal("credit_amount", "贷方发生"),
            XlsxColumn.text("closing_direction", "期末余额方向"),
            XlsxColumn.decimal("closing_amount", "期末余额"));

    private final SubjectBalanceReportMapper mapper;
    private final XlsxExportSupport exportSupport;

    public SubjectBalanceReportService(SubjectBalanceReportMapper mapper, XlsxExportSupport exportSupport) {
        this.mapper = mapper;
        this.exportSupport = exportSupport;
    }

    /**
     * 分页查询科目余额表。
     *
     * @param dimension  DAY | MONTH（缺省 MONTH）
     * @param from       期间起点：日 yyyy-MM-dd、月 yyyy-MM（缺省当月/当月整月）
     * @param to         期间终点（缺省同上）
     * @param level      报表科目级别 1/2/3（缺省 3）
     * @param subjectCode 科目编码前缀过滤（可空，选一级即看其子树）
     * @param currency   币种过滤（可空）
     * @param page       页码（从 1 起）
     * @param pageSize   每页条数（≤200）
     */
    @Transactional(readOnly = true)
    public PageResponse<SubjectBalanceRow> page(String dimension, String from, String to,
                                                Integer level, String subjectCode, String currency,
                                                Integer page, Integer pageSize) {
        // 分页合法性校验前置到全量聚合之前（非法分页直接 400，不执行聚合 SQL）
        int p = page == null ? 1 : page;
        int size = pageSize == null ? 20 : pageSize;
        if (p < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw BizException.badRequest("REPORT_PAGE_INVALID",
                    "page 最小为 1，pageSize 取值 1～" + MAX_PAGE_SIZE);
        }

        List<SubjectBalanceRow> rows = exportRows(dimension, from, to, level, subjectCode, currency).rows();
        ensureResultLimit(rows.size());
        int fromIndex = Math.min((p - 1) * size, rows.size());
        int toIndex = Math.min(fromIndex + size, rows.size());
        return new PageResponse<>(rows.size(), p, size, rows.subList(fromIndex, toIndex));
    }

    /**
     * 分页行数上限：聚合行超 {@code fmp.export.max-rows} 返回 422（与导出同一行数口径，
     * 防止大范围全量聚合失控），语义为在线查询结果超限（REPORT_RESULT_TOO_LARGE）。
     */
    private void ensureResultLimit(long total) {
        if (total > exportSupport.maxRows()) {
            throw BizException.unprocessable("REPORT_RESULT_TOO_LARGE",
                    "查询结果超过上限 " + exportSupport.maxRows() + " 行，请缩小查询范围",
                    Map.of("total", total, "maxRows", exportSupport.maxRows()));
        }
    }

    /**
     * 导出全部行（与分页同一查询口径：同条件聚合、同排序；行数受日 ≤31 天 / 月 ≤12 月
     * 范围上限约束，聚合后已在内存，无需 keyset 分批），并带回解析后的期间起止
     * （含缺省默认值）供导出文件名携带期间。参数校验与分页一致（缺 page/pageSize）。
     */
    @Transactional(readOnly = true)
    public SubjectBalanceExport exportRows(String dimension, String from, String to,
                                           Integer level, String subjectCode, String currency) {
        String dim = normalize(dimension);
        if (dim == null) {
            dim = "MONTH";
        }
        if (!"DAY".equals(dim) && !"MONTH".equals(dim)) {
            throw BizException.badRequest("REPORT_DIMENSION_INVALID", "dimension 仅支持 DAY / MONTH：" + dim);
        }
        int lvl = level == null ? 3 : level;
        if (lvl < 1 || lvl > 3) {
            throw BizException.badRequest("REPORT_LEVEL_INVALID", "level 仅支持 1/2/3：" + lvl);
        }

        LocalDate dateFrom;
        LocalDate dateTo;
        List<String> periodAxis;
        String periodFrom;
        String periodTo;
        if ("DAY".equals(dim)) {
            LocalDate[] range = resolveDayRange(from, to);
            dateFrom = range[0];
            dateTo = range[1];
            periodAxis = dayAxis(dateFrom, dateTo);
            periodFrom = dateFrom.toString();
            periodTo = dateTo.toString();
        } else {
            YearMonth[] range = resolveMonthRange(from, to);
            dateFrom = range[0].atDay(1);
            dateTo = range[1].atEndOfMonth();
            periodAxis = monthAxis(range[0], range[1]);
            periodFrom = String.format("%04d-%02d", range[0].getYear(), range[0].getMonthValue());
            periodTo = String.format("%04d-%02d", range[1].getYear(), range[1].getMonthValue());
        }

        List<SubjectActivityAggregateRow> activity =
                mapper.selectActivity(lvl, normalize(subjectCode), normalize(currency), dim, dateFrom, dateTo);
        List<SubjectOpeningNetRow> openings =
                mapper.selectOpening(lvl, normalize(subjectCode), normalize(currency), dateFrom);

        List<SubjectBalanceRow> rows = assembleRows(dim, periodAxis, activity, openings);

        rows.sort(Comparator.comparing(SubjectBalanceRow::subjectCode, String::compareTo)
                .thenComparing(SubjectBalanceRow::period, String::compareTo));
        return new SubjectBalanceExport(rows, periodFrom, periodTo);
    }

    /**
     * 导出写出：行值与列定义对齐——科目列输出「编码 名称」（与页面科目单元格一致，无则空单元格）、
     * 方向列输出页面同款中文文案（借/贷/平）、金额两位小数十进制字符串转 BigDecimal 数值单元格。
     * 不触库（行已在内存），在异步流线程执行，无需事务。
     */
    public void writeExport(OutputStream out, List<SubjectBalanceRow> rows) {
        exportSupport.write(out, EXPORT_COLUMNS,
                () -> rows.stream().map(SubjectBalanceReportService::toExportRow).iterator());
    }

    private static List<?> toExportRow(SubjectBalanceRow r) {
        int lvl = r.level() == null ? 0 : r.level();
        return Arrays.asList(
                r.period(),
                subjectCell(r.rootCode(), r.rootName()),
                lvl == 2 ? subjectCell(r.subjectCode(), r.subjectName()) : subjectCell(r.parentCode(), r.parentName()),
                lvl == 3 ? subjectCell(r.subjectCode(), r.subjectName()) : null,
                r.currency(),
                BalanceDirection.valueOf(r.openingDirection()).label(),
                new BigDecimal(r.openingAmount()),
                new BigDecimal(r.debitAmount()),
                new BigDecimal(r.creditAmount()),
                BalanceDirection.valueOf(r.closingDirection()).label(),
                new BigDecimal(r.closingAmount()));
    }

    /** 科目单元格：「编码 名称」（与页面 subjectCell 展示一致；无编码为空单元格；科目明细账导出复用） */
    static String subjectCell(String code, String name) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return name == null || name.isBlank() ? code : code + " " + name;
    }

    // ------------------------------------------------------------- 期间解析与校验（越界或颠倒 400）

    /** 日维度期间：yyyy-MM-dd，缺省当月整月；跨度 ≤31 天（含首尾），颠倒拒绝 */
    private LocalDate[] resolveDayRange(String from, String to) {
        LocalDate today = LocalDate.now();
        LocalDate defaultFrom = today.withDayOfMonth(1);
        LocalDate defaultTo = today.withDayOfMonth(today.lengthOfMonth());
        LocalDate f = parseDate(from, "REPORT_DATE_INVALID", "from 须为 yyyy-MM-dd 日期", defaultFrom);
        LocalDate t = parseDate(to, "REPORT_DATE_INVALID", "to 须为 yyyy-MM-dd 日期", defaultTo);
        if (f.isAfter(t)) {
            throw BizException.badRequest("REPORT_RANGE_REVERSED", "开始日期不能晚于结束日期");
        }
        long days = t.toEpochDay() - f.toEpochDay() + 1;
        if (days > MAX_DAY_RANGE_DAYS) {
            throw BizException.badRequest("REPORT_RANGE_TOO_WIDE",
                    "日维度范围最多 " + MAX_DAY_RANGE_DAYS + " 天（当前 " + days + " 天），请缩小查询范围");
        }
        return new LocalDate[]{f, t};
    }

    /** 月维度期间：yyyy-MM，缺省当月；连续 ≤12 个月（含两端），颠倒拒绝 */
    private YearMonth[] resolveMonthRange(String from, String to) {
        YearMonth current = YearMonth.now();
        YearMonth f = parseMonth(from, defaultMonthOf(current));
        YearMonth t = parseMonth(to, defaultMonthOf(current));
        if (f.isAfter(t)) {
            throw BizException.badRequest("REPORT_RANGE_REVERSED", "开始月份不能晚于结束月份");
        }
        int months = (t.getYear() - f.getYear()) * 12 + (t.getMonthValue() - f.getMonthValue()) + 1;
        if (months > MAX_MONTH_RANGE_MONTHS) {
            throw BizException.badRequest("REPORT_RANGE_TOO_WIDE",
                    "月维度范围最多 " + MAX_MONTH_RANGE_MONTHS + " 个连续月（当前 " + months + " 个月），请缩小查询范围");
        }
        return new YearMonth[]{f, t};
    }

    private LocalDate parseDate(String raw, String code, String message, LocalDate fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw BizException.badRequest(code, message + "：" + raw);
        }
    }

    private YearMonth parseMonth(String raw, YearMonth fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String v = raw.trim();
        try {
            YearMonth m = YearMonth.parse(v);
            if (!v.equals(String.format("%04d-%02d", m.getYear(), m.getMonthValue()))) {
                throw new DateTimeParseException("月份须为 yyyy-MM", v, 0);
            }
            return m;
        } catch (DateTimeParseException e) {
            throw BizException.badRequest("REPORT_MONTH_INVALID", "月份须为 yyyy-MM：" + v);
        }
    }

    private static YearMonth defaultMonthOf(YearMonth current) {
        return current;
    }

    // ------------------------------------------------------------- 期间轴与行组装

    /** 日维度期间轴（yyyy-MM-dd 升序） */
    private List<String> dayAxis(LocalDate from, LocalDate to) {
        List<String> axis = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            axis.add(d.toString());
        }
        return axis;
    }

    /** 月维度期间轴（yyyy-MM 升序） */
    private List<String> monthAxis(YearMonth from, YearMonth to) {
        List<String> axis = new ArrayList<>();
        for (YearMonth m = from; !m.isAfter(to); m = m.plusMonths(1)) {
            axis.add(String.format("%04d-%02d", m.getYear(), m.getMonthValue()));
        }
        return axis;
    }

    /**
     * 行组装：按「科目 × 币种」沿期间轴逐期推进期初/期末；期内无活动但余额非零的期间也出行；
     * 完全无账（无活动且期初为零）的科目不出行。
     */
    private List<SubjectBalanceRow> assembleRows(String dimension, List<String> periodAxis,
                                                 List<SubjectActivityAggregateRow> activity,
                                                 List<SubjectOpeningNetRow> openings) {
        // 科目 × 币种 → 各期间发生额（TreeMap 按期间升序）；及科目展示快照
        Map<String, TreeMap<String, BigDecimal[]>> activityBySubject = new HashMap<>();
        Map<String, SubjectActivityAggregateRow> display = new HashMap<>();
        for (SubjectActivityAggregateRow r : activity) {
            String key = r.getSubjectId() + "|" + r.getCurrency();
            activityBySubject.computeIfAbsent(key, k -> new TreeMap<>())
                    .computeIfAbsent(r.getPeriod(), k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            BigDecimal[] sums = activityBySubject.get(key).get(r.getPeriod());
            sums[0] = sums[0].add(nvl(r.getDebitAmount()));
            sums[1] = sums[1].add(nvl(r.getCreditAmount()));
            display.putIfAbsent(key, r);
        }

        Map<String, BigDecimal> openingBySubject = new HashMap<>();
        for (SubjectOpeningNetRow r : openings) {
            String key = r.getSubjectId() + "|" + r.getCurrency();
            openingBySubject.merge(key, nvl(r.getOpeningNet()), BigDecimal::add);
            display.putIfAbsent(key, toDisplay(r));
        }

        List<SubjectBalanceRow> rows = new ArrayList<>();
        for (Map.Entry<String, TreeMap<String, BigDecimal[]>> entry : activityBySubject.entrySet()) {
            rows.addAll(buildRows(entry.getKey(), entry.getValue(), openingBySubject, display, periodAxis));
        }
        // 仅有期初（范围内零发生但余额非零）的科目 × 币种
        for (String key : openingBySubject.keySet()) {
            if (!activityBySubject.containsKey(key)) {
                rows.addAll(buildRows(key, new TreeMap<>(), openingBySubject, display, periodAxis));
            }
        }
        return rows;
    }

    /** 单个「科目 × 币种」沿期间轴推进行：期初 + 借 − 贷 = 期末，方向由净额推导 */
    private List<SubjectBalanceRow> buildRows(String key, TreeMap<String, BigDecimal[]> activityOfSubject,
                                              Map<String, BigDecimal> openingBySubject,
                                              Map<String, SubjectActivityAggregateRow> display,
                                              List<String> periodAxis) {
        SubjectActivityAggregateRow d = display.get(key);
        BigDecimal opening = openingBySubject.getOrDefault(key, BigDecimal.ZERO);
        List<SubjectBalanceRow> rows = new ArrayList<>();
        for (String period : periodAxis) {
            BigDecimal[] sums = activityOfSubject.get(period);
            BigDecimal debit = sums == null ? BigDecimal.ZERO : sums[0];
            BigDecimal credit = sums == null ? BigDecimal.ZERO : sums[1];
            BigDecimal closing = opening.add(debit).subtract(credit);
            if (debit.compareTo(BigDecimal.ZERO) != 0
                    || credit.compareTo(BigDecimal.ZERO) != 0
                    || opening.compareTo(BigDecimal.ZERO) != 0
                    || closing.compareTo(BigDecimal.ZERO) != 0) {
                rows.add(new SubjectBalanceRow(
                        d.getSubjectId(), d.getSubjectCode(), d.getSubjectName(), d.getSubjectLevel(),
                        d.getRootCode(), d.getRootName(), d.getParentCode(), d.getParentName(),
                        d.getCurrency(), period,
                        BalanceDirection.fromNet(opening).name(), plainAbs(opening),
                        plain(debit), plain(credit),
                        BalanceDirection.fromNet(closing).name(), plainAbs(closing)));
            }
            opening = closing;
        }
        return rows;
    }

    /** 金额统一两位小数十进制字符串（NUMERIC(28,2) 口径）；发生额保留符号（红冲负数行） */
    private static String plain(BigDecimal v) {
        return v.setScale(2).toPlainString();
    }

    /** 余额金额：统一两位小数并取绝对值（「方向 + 绝对值」展示口径，方向单独传输） */
    private static String plainAbs(BigDecimal v) {
        return v.abs().setScale(2).toPlainString();
    }

    private static SubjectActivityAggregateRow toDisplay(SubjectOpeningNetRow r) {
        SubjectActivityAggregateRow d = new SubjectActivityAggregateRow();
        d.setSubjectId(r.getSubjectId());
        d.setSubjectCode(r.getSubjectCode());
        d.setSubjectName(r.getSubjectName());
        d.setSubjectLevel(r.getSubjectLevel());
        d.setRootCode(r.getRootCode());
        d.setRootName(r.getRootName());
        d.setParentCode(r.getParentCode());
        d.setParentName(r.getParentName());
        d.setCurrency(r.getCurrency());
        d.setDebitAmount(BigDecimal.ZERO);
        d.setCreditAmount(BigDecimal.ZERO);
        return d;
    }

    private static BigDecimal nvl(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        return v.isEmpty() ? null : v;
    }
}
