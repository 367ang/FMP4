package com.fmp.accounting.posting.service;

import com.fmp.accounting.audit.service.AttachmentService;
import com.fmp.accounting.posting.api.VoucherAttachmentView;
import com.fmp.accounting.posting.api.VoucherDetailResponse;
import com.fmp.accounting.posting.api.VoucherEntryResponse;
import com.fmp.accounting.posting.api.VoucherListResponse;
import com.fmp.accounting.posting.domain.EntryLine;
import com.fmp.accounting.posting.domain.Voucher;
import com.fmp.accounting.posting.infra.EntryLineMapper;
import com.fmp.accounting.posting.infra.VoucherListRow;
import com.fmp.accounting.posting.infra.VoucherMapper;
import com.fmp.accounting.posting.infra.VoucherQueryMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.XlsxColumn;
import com.fmp.accounting.shared.support.XlsxStreamer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.OutputStream;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;

/**
 * 凭证查询服务（P4-12；P5-06 契约收紧 + 导出；概要设计 §4.2 + §9.1）：列表 + 明细 + 分录
 * + 冲销双向穿透 + 导出（与分页同一筛选条件与排序键的 keyset 流式导出，口径由同一查询服务保证）。
 *
 * <p>交互约定（服务端强制）：日期跨度最多 31 天（§4.2 列表口径）；服务端分页
 * （page 从 1 起，pageSize 上限 200）；冲销穿透双向——冲销凭证回链原凭证号、
 * 原凭证回链其有效红冲凭证号（对向展示仅在查询层，不写回存储）。
 * 批次状态/统计由前端组合既有 GET /api/v1/batch-jobs/{id}（batch_job 唯一来源）。
 */
@Service
public class VoucherQueryService {

    private static final int MAX_SPAN_DAYS = 31;
    private static final int MAX_PAGE_SIZE = 200;
    /** 导出 keyset 分批大小（§10.3 统一导出：每批 2,000 行流式拉取） */
    private static final int EXPORT_BATCH_SIZE = 2000;

    /** 凭证列表导出列 = 页面列（文本列公式前缀转义由 XlsxStreamer 公共件完成） */
    private static final List<XlsxColumn> EXPORT_COLUMNS = List.of(
            XlsxColumn.text("voucher_no", "凭证号"),
            XlsxColumn.date("accounting_date", "会计日期"),
            XlsxColumn.text("source_type", "来源"),
            XlsxColumn.text("entry_kind", "种类"),
            XlsxColumn.text("review_status", "复核状态"),
            XlsxColumn.text("effective_status", "生效状态"),
            XlsxColumn.text("reversal_status", "冲销状态"),
            XlsxColumn.text("summary", "摘要"));

    /** 单张凭证分录导出列 = 明细抽屉分录列 */
    private static final List<XlsxColumn> ENTRY_EXPORT_COLUMNS = List.of(
            XlsxColumn.text("line_no", "行号"),
            XlsxColumn.text("subject_code", "科目编码"),
            XlsxColumn.text("subject_name", "科目名称"),
            XlsxColumn.text("direction", "方向"),
            XlsxColumn.decimal("amount", "金额"),
            XlsxColumn.text("currency", "币种"));

    private final VoucherQueryMapper voucherQueryMapper;
    private final VoucherMapper voucherMapper;
    private final EntryLineMapper entryLineMapper;
    private final AttachmentService attachmentService;

    /** 导出行数上限（fmp.export.max-rows，默认 100000；测试调低覆盖 422） */
    private final int exportMaxRows;

    public VoucherQueryService(VoucherQueryMapper voucherQueryMapper,
                               VoucherMapper voucherMapper,
                               EntryLineMapper entryLineMapper,
                               AttachmentService attachmentService,
                               @Value("${fmp.export.max-rows:100000}") int exportMaxRows) {
        this.voucherQueryMapper = voucherQueryMapper;
        this.voucherMapper = voucherMapper;
        this.entryLineMapper = entryLineMapper;
        this.attachmentService = attachmentService;
        this.exportMaxRows = exportMaxRows;
    }

    /**
     * 凭证列表（服务端分页）。
     */
    @Transactional(readOnly = true)
    public PageResponse<VoucherListResponse> page(String voucherNo, LocalDate dateFrom, LocalDate dateTo,
                                                  String sourceType, String entryKind,
                                                  String reviewStatus, String effectiveStatus,
                                                  int page, int pageSize) {
        requireSpan(dateFrom, dateTo);
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        long total = voucherQueryMapper.countPage(voucherNo, dateFrom, dateTo,
                sourceType, entryKind, reviewStatus, effectiveStatus);
        List<VoucherListResponse> list = voucherQueryMapper.selectPage(voucherNo, dateFrom, dateTo,
                        sourceType, entryKind, reviewStatus, effectiveStatus,
                        (safePage - 1) * safeSize, safeSize)
                .stream().map(VoucherQueryService::toListResponse).toList();
        return new PageResponse<>(total, safePage, safeSize, list);
    }

    /**
     * 导出计数（与列表分页同条件；先 COUNT 再流式写出的调用约定）。
     */
    @Transactional(readOnly = true)
    public long countExport(String voucherNo, LocalDate dateFrom, LocalDate dateTo,
                            String sourceType, String entryKind,
                            String reviewStatus, String effectiveStatus) {
        requireSpan(dateFrom, dateTo);
        return voucherQueryMapper.countPage(voucherNo, dateFrom, dateTo,
                sourceType, entryKind, reviewStatus, effectiveStatus);
    }

    /**
     * 凭证列表导出：与分页查询共用 WHERE 与排序键（会计日期、主键降序），
     * 按 keyset 每批 {@value #EXPORT_BATCH_SIZE} 行流式拉取，经 shared 流式 xlsx 公共件写出。
     */
    public void exportList(String voucherNo, LocalDate dateFrom, LocalDate dateTo,
                           String sourceType, String entryKind,
                           String reviewStatus, String effectiveStatus,
                           OutputStream out) {
        new XlsxStreamer(exportMaxRows).write(out, EXPORT_COLUMNS,
                exportListRows(voucherNo, dateFrom, dateTo, sourceType, entryKind,
                        reviewStatus, effectiveStatus));
    }

    /**
     * 单张凭证分录导出：凭证不存在 404；列与在线分录明细一致。
     */
    public void exportEntries(Long voucherId, OutputStream out) {
        List<EntryLine> lines = entryLineMapper.selectByVoucherId(requireVoucher(voucherId).id());
        new XlsxStreamer(exportMaxRows).write(out, ENTRY_EXPORT_COLUMNS, lines.stream()
                .map(l -> java.util.Arrays.<Object>asList(String.valueOf(l.lineNo()), l.subjectCode(),
                        l.subjectName(), l.direction().name(), l.amount(), l.currency()))
                .iterator());
    }

    /**
     * 单张凭证分录计数（导出上限校验用；凭证不存在时 404）。
     */
    @Transactional(readOnly = true)
    public long countEntries(Long voucherId) {
        requireVoucher(voucherId);
        return entryLineMapper.selectByVoucherId(voucherId).size();
    }

    /**
     * 凭证明细（含冲销双向穿透：冲销凭证回链原凭证号；原凭证回链有效红冲凭证号）。
     */
    @Transactional(readOnly = true)
    public VoucherDetailResponse detail(Long voucherId) {
        var voucher = requireVoucher(voucherId);
        // 冲销穿透（双向）：冲销凭证 → 原凭证；原凭证 → 有效红冲凭证
        Long originalVoucherId = voucher.reversalOfVoucherId();
        String originalVoucherNo = null;
        if (originalVoucherId != null) {
            var original = voucherMapper.selectById(originalVoucherId).orElse(null);
            originalVoucherNo = original == null ? null : original.voucherNo();
        }
        String reversalNo = voucherQueryMapper.selectActiveReversalVoucherNo(voucherId);
        // 手工凭证回填（P4-11）：凭证表引用（动态字段渲染）/币种/驳回原因/附件列表（11FE 回显）
        // 系统凭证两列全 NULL 时 MyBatis 返回 null（returnInstanceForEmptyRow 默认关闭），需防护
        var extras = voucherQueryMapper.selectExtras(voucherId);
        Long voucherTemplateId = extras == null ? null : (Long) extras.get("voucher_template_id");
        String rejectReason = extras == null ? null : (String) extras.get("reject_reason");
        List<EntryLine> entries = entryLineMapper.selectByVoucherId(voucherId);
        List<VoucherAttachmentView> attachments = attachmentService
                .listByObject("voucher", String.valueOf(voucherId)).stream()
                .map(a -> new VoucherAttachmentView(a.getId(), a.getFileName(), a.getSizeBytes()))
                .toList();
        return new VoucherDetailResponse(
                voucher.id(),
                voucher.voucherNo(),
                voucher.voucherFamily().name(),
                voucher.accountingDate().toString(),
                voucher.sourceType().name(),
                voucher.reviewStatus().name(),
                voucher.effectiveStatus().name(),
                voucher.reversalStatus().name(),
                voucher.entryKind().name(),
                voucher.summary(),
                voucher.batchId(),
                voucher.rowVersion(),
                originalVoucherId,
                originalVoucherNo,
                reversalNo,
                voucherTemplateId,
                rejectReason,
                entries.isEmpty() ? null : entries.get(0).currency(),
                attachments);
    }

    /**
     * 分录明细（科目快照/方向/金额/币种；金额按方向承载符号，负数为红冲行）。
     */
    @Transactional(readOnly = true)
    public List<VoucherEntryResponse> entries(Long voucherId) {
        requireVoucher(voucherId);
        return entryLineMapper.selectByVoucherId(voucherId).stream()
                .map(l -> new VoucherEntryResponse(l.lineNo(), l.subjectId(), l.subjectCode(),
                        l.subjectName(), l.direction().name(), l.amount().toPlainString(),
                        l.currency(), l.attrs()))
                .toList();
    }

    // ------------------------------------------------------------- 辅助

    private static VoucherListResponse toListResponse(VoucherListRow row) {
        return new VoucherListResponse(row.id(), row.voucherNo(), row.voucherFamily(),
                row.accountingDate(), row.sourceType(), row.reviewStatus(), row.effectiveStatus(),
                row.reversalStatus(), row.entryKind(), row.reversalOfVoucherId(), row.summary(),
                row.batchId());
    }

    /**
     * 列表导出行迭代器：与分页同排序键（会计日期、主键降序）的 keyset 分批拉取——
     * 首批不裁剪，其后以本批末行 {@code (accounting_date, id)} 作为下一批开窗条件。
     */
    private Iterator<List<?>> exportListRows(String voucherNo, LocalDate dateFrom, LocalDate dateTo,
                                             String sourceType, String entryKind,
                                             String reviewStatus, String effectiveStatus) {
        return new Iterator<>() {
            private final Deque<VoucherListRow> buffer = new ArrayDeque<>();
            private LocalDate keyDate;
            private Long keyId;
            private boolean exhausted;

            @Override
            public boolean hasNext() {
                if (buffer.isEmpty() && !exhausted) {
                    List<VoucherListRow> batch = voucherQueryMapper.selectExportBatch(
                            voucherNo, dateFrom, dateTo, sourceType, entryKind,
                            reviewStatus, effectiveStatus, keyDate, keyId, EXPORT_BATCH_SIZE);
                    exhausted = batch.size() < EXPORT_BATCH_SIZE;
                    if (!batch.isEmpty()) {
                        var last = batch.get(batch.size() - 1);
                        keyDate = last.accountingDate();
                        keyId = last.id();
                        buffer.addAll(batch);
                    }
                }
                return !buffer.isEmpty();
            }

            @Override
            public List<?> next() {
                VoucherListRow row = buffer.poll();
                if (row == null) {
                    throw new IllegalStateException("导出行迭代器越界（未先 hasNext）");
                }
                // 行值允许 null（可空列写空单元格）；List.of 不允许 null 元素
                return java.util.Arrays.asList(row.voucherNo(), row.accountingDate(), row.sourceType(),
                        row.entryKind(), row.reviewStatus(), row.effectiveStatus(), row.reversalStatus(),
                        row.summary());
            }
        };
    }

    private Voucher requireVoucher(Long voucherId) {
        return voucherMapper.selectById(voucherId)
                .orElseThrow(() -> BizException.notFound("POST_VOUCHER_NOT_FOUND", "凭证不存在：" + voucherId));
    }

    private void requireSpan(LocalDate dateFrom, LocalDate dateTo) {
        if (dateFrom != null && dateTo != null
                && dateTo.toEpochDay() - dateFrom.toEpochDay() >= MAX_SPAN_DAYS) {
            throw BizException.badRequest("POST_QUERY_SPAN_TOO_LARGE",
                    "查询日期跨度最多 31 天（§4.2）：" + dateFrom + " ~ " + dateTo);
        }
    }
}
