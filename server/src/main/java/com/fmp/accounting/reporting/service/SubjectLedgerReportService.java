package com.fmp.accounting.reporting.service;

import com.fmp.accounting.reporting.api.SubjectBalanceExport;
import com.fmp.accounting.reporting.api.SubjectBalanceRow;
import com.fmp.accounting.reporting.api.SubjectLedgerEntryRow;
import com.fmp.accounting.reporting.api.SubjectLedgerExport;
import com.fmp.accounting.reporting.api.SubjectLedgerRow;
import com.fmp.accounting.reporting.domain.BalanceDirection;
import com.fmp.accounting.reporting.infra.SubjectEntryLineRow;
import com.fmp.accounting.reporting.infra.SubjectLedgerReportMapper;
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
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 科目明细账查询服务（工单 05，概要设计 §9.1）：行 = 三级科目 × 会计月 × 币种，
 * 展示所属一级/二级科目、期初/借/贷/期末；按科目编码、期间排序；月范围 ≤12 个连续月。
 *
 * <p>口径勾稽（规格「报表勾稽」）：明细账行与余额表三级行同源——汇总行直接复用
 * {@link SubjectBalanceReportService}（level=3、MONTH 同一聚合 SQL、同一期初/期末推进与排序），
 * 两者按构造保证相等，不维护第二套余额算法。分录明细为独立只读 SQL
 * （entry_line JOIN voucher，只取有效凭证），服务端分页。
 */
@Service
public class SubjectLedgerReportService {

    private static final int MAX_PAGE_SIZE = 200;

    /** 明细账 = 余额表聚合的 MONTH 维度、三级科目行（勾稽口径复用同一实现） */
    private static final String BALANCE_DIMENSION_MONTH = "MONTH";
    private static final int BALANCE_REPORT_LEVEL_SUBJECT = 3;

    /** 科目明细账导出列 = 页面列（科目列输出「编码 名称」；期初/期末与余额表导出一致拆「方向 + 金额」两列） */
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

    private final SubjectBalanceReportService balanceReportService;
    private final SubjectLedgerReportMapper mapper;
    private final XlsxExportSupport exportSupport;

    public SubjectLedgerReportService(SubjectBalanceReportService balanceReportService,
                                      SubjectLedgerReportMapper mapper,
                                      XlsxExportSupport exportSupport) {
        this.balanceReportService = balanceReportService;
        this.mapper = mapper;
        this.exportSupport = exportSupport;
    }

    /**
     * 分页查询科目明细账。
     *
     * @param monthFrom   期间起点 yyyy-MM（期间必填，缺失 400 REPORT_QUERY_PERIOD_REQUIRED；
     *                    连续 ≤12 个月，颠倒拒绝）
     * @param monthTo     期间终点 yyyy-MM（必填，同上）
     * @param subjectCode 三级科目编码或前缀过滤（可空）
     * @param currency    币种过滤（可空）
     * @param page        页码（从 1 起）
     * @param pageSize    每页条数（≤200）
     */
    @Transactional(readOnly = true)
    public PageResponse<SubjectLedgerRow> page(String monthFrom, String monthTo, String subjectCode,
                                               String currency, Integer page, Integer pageSize) {
        // 分页合法性校验前置到聚合之前（非法分页直接 400，不执行聚合 SQL）
        int p = page == null ? 1 : page;
        int size = pageSize == null ? 20 : pageSize;
        if (p < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw BizException.badRequest("REPORT_PAGE_INVALID",
                    "page 最小为 1，pageSize 取值 1～" + MAX_PAGE_SIZE);
        }

        List<SubjectLedgerRow> rows = exportRows(monthFrom, monthTo, subjectCode, currency).rows();
        ensureResultLimit(rows.size());
        int fromIndex = Math.min((p - 1) * size, rows.size());
        int toIndex = Math.min(fromIndex + size, rows.size());
        return new PageResponse<>(rows.size(), p, size, rows.subList(fromIndex, toIndex));
    }

    /**
     * 导出全部行（与分页同一查询口径）。期间解析与范围校验（月须为 yyyy-MM、连续 ≤12 个月、
     * 颠倒 400）复用余额表服务同一实现（错误码 REPORT_MONTH_INVALID / REPORT_RANGE_TOO_WIDE /
     * REPORT_RANGE_REVERSED 一致），并带回解析后的期间起止供导出文件名携带期间。
     */
    @Transactional(readOnly = true)
    public SubjectLedgerExport exportRows(String monthFrom, String monthTo, String subjectCode, String currency) {
        SubjectBalanceExport base = balanceReportService.exportRows(
                BALANCE_DIMENSION_MONTH, monthFrom, monthTo, BALANCE_REPORT_LEVEL_SUBJECT, subjectCode, currency);
        List<SubjectLedgerRow> rows = base.rows().stream().map(SubjectLedgerReportService::toLedgerRow).toList();
        return new SubjectLedgerExport(rows, base.periodFrom(), base.periodTo());
    }

    /**
     * 分页行数上限：聚合行超 {@code fmp.export.max-rows} 返回 422（与导出同一行数口径，
     * 防止 12 个月大范围全量聚合失控），语义为在线查询结果超限（REPORT_RESULT_TOO_LARGE）。
     */
    private void ensureResultLimit(long total) {
        if (total > exportSupport.maxRows()) {
            throw BizException.unprocessable("REPORT_RESULT_TOO_LARGE",
                    "查询结果超过上限 " + exportSupport.maxRows() + " 行，请缩小查询范围",
                    Map.of("total", total, "maxRows", exportSupport.maxRows()));
        }
    }

    /**
     * 导出写出：行值与列定义对齐——明细账恒为三级行（一级 = root、二级 = parent、三级 = 本行），
     * 方向列输出页面同款中文文案（借/贷/平）、金额两位小数转 BigDecimal 数值单元格。
     * 不触库（行已在内存），在异步流线程执行，无需事务。
     */
    public void writeExport(OutputStream out, List<SubjectLedgerRow> rows) {
        exportSupport.write(out, EXPORT_COLUMNS,
                () -> rows.stream().map(SubjectLedgerReportService::toExportRow).iterator());
    }

    /** 余额表三级行 → 明细账行（口径同一，仅去掉恒为 3 的报表级别字段） */
    private static SubjectLedgerRow toLedgerRow(SubjectBalanceRow r) {
        return new SubjectLedgerRow(r.subjectId(), r.subjectCode(), r.subjectName(),
                r.rootCode(), r.rootName(), r.parentCode(), r.parentName(),
                r.currency(), r.period(),
                r.openingDirection(), r.openingAmount(), r.debitAmount(), r.creditAmount(),
                r.closingDirection(), r.closingAmount());
    }

    private static List<?> toExportRow(SubjectLedgerRow r) {
        return Arrays.asList(
                r.period(),
                SubjectBalanceReportService.subjectCell(r.rootCode(), r.rootName()),
                SubjectBalanceReportService.subjectCell(r.parentCode(), r.parentName()),
                SubjectBalanceReportService.subjectCell(r.subjectCode(), r.subjectName()),
                r.currency(),
                BalanceDirection.valueOf(r.openingDirection()).label(),
                new BigDecimal(r.openingAmount()),
                new BigDecimal(r.debitAmount()),
                new BigDecimal(r.creditAmount()),
                BalanceDirection.valueOf(r.closingDirection()).label(),
                new BigDecimal(r.closingAmount()));
    }

    // ------------------------------------------------------------- 分录明细（科目穿透第二跳）

    /**
     * 分录明细分页：某三级科目某月有效凭证的分录行（会计日期、凭证号、行号排序，服务端分页）。
     *
     * @param subjectCode 三级科目编码（必填，精确匹配）
     * @param month       会计月 yyyy-MM（必填）
     * @param currency    币种过滤（可空）
     */
    @Transactional(readOnly = true)
    public PageResponse<SubjectLedgerEntryRow> pageEntries(String subjectCode, String month, String currency,
                                                           Integer page, Integer pageSize) {
        String code = normalize(subjectCode);
        if (code == null) {
            throw BizException.badRequest("REPORT_SUBJECT_CODE_REQUIRED", "subjectCode 必填（三级科目编码）");
        }
        String m = normalize(month);
        if (m == null) {
            throw BizException.badRequest("REPORT_MONTH_REQUIRED", "month 必填（yyyy-MM）");
        }
        YearMonth ym = parseMonth(m);
        LocalDate dateFrom = ym.atDay(1);
        LocalDate dateTo = ym.atEndOfMonth();

        int p = page == null ? 1 : page;
        int size = pageSize == null ? 20 : pageSize;
        if (p < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw BizException.badRequest("REPORT_PAGE_INVALID",
                    "page 最小为 1，pageSize 取值 1～" + MAX_PAGE_SIZE);
        }

        String cur = normalize(currency);
        long total = mapper.countEntries(code, dateFrom, dateTo, cur);
        List<SubjectEntryLineRow> lines =
                mapper.selectEntries(code, dateFrom, dateTo, cur, (p - 1) * size, size);
        List<SubjectLedgerEntryRow> rows = lines.stream().map(SubjectLedgerReportService::toEntryRow).toList();
        return new PageResponse<>(total, p, size, rows);
    }

    private static SubjectLedgerEntryRow toEntryRow(SubjectEntryLineRow r) {
        return new SubjectLedgerEntryRow(r.getAccountingDate().toString(), r.getVoucherNo(),
                r.getSummary(), r.getDirection(), plain(r.getAmount()), r.getCurrency(), r.getVoucherId());
    }

    /** 月份解析：yyyy-MM（严格两位月），非法 400（与余额表同错误码） */
    private static YearMonth parseMonth(String raw) {
        try {
            YearMonth m = YearMonth.parse(raw);
            if (!raw.equals(String.format("%04d-%02d", m.getYear(), m.getMonthValue()))) {
                throw new DateTimeParseException("月份须为 yyyy-MM", raw, 0);
            }
            return m;
        } catch (DateTimeParseException e) {
            throw BizException.badRequest("REPORT_MONTH_INVALID", "月份须为 yyyy-MM：" + raw);
        }
    }

    /** 金额统一两位小数十进制字符串（NUMERIC(28,2) 口径，保留符号——红冲负数行） */
    private static String plain(BigDecimal v) {
        return v.setScale(2).toPlainString();
    }

    private static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        return v.isEmpty() ? null : v;
    }
}
