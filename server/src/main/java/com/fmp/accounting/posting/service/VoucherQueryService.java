package com.fmp.accounting.posting.service;

import com.fmp.accounting.posting.infra.EntryLineMapper;
import com.fmp.accounting.posting.infra.VoucherMapper;
import com.fmp.accounting.posting.infra.VoucherQueryMapper;
import com.fmp.accounting.shared.api.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 凭证查询服务（P4-12；概要设计 §4.2 + §9.1）：列表 + 明细 + 冲销双向穿透。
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

    private final VoucherQueryMapper voucherQueryMapper;
    private final VoucherMapper voucherMapper;
    private final EntryLineMapper entryLineMapper;
    private final com.fmp.accounting.audit.service.AttachmentService attachmentService;

    public VoucherQueryService(VoucherQueryMapper voucherQueryMapper,
                               VoucherMapper voucherMapper,
                               EntryLineMapper entryLineMapper,
                               com.fmp.accounting.audit.service.AttachmentService attachmentService) {
        this.voucherQueryMapper = voucherQueryMapper;
        this.voucherMapper = voucherMapper;
        this.entryLineMapper = entryLineMapper;
        this.attachmentService = attachmentService;
    }

    /**
     * 凭证列表（服务端分页）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> page(String voucherNo, LocalDate dateFrom, LocalDate dateTo,
                                    String sourceType, String entryKind,
                                    String reviewStatus, String effectiveStatus,
                                    int page, int pageSize) {
        requireSpan(dateFrom, dateTo);
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        long total = voucherQueryMapper.countPage(voucherNo, dateFrom, dateTo,
                sourceType, entryKind, reviewStatus, effectiveStatus);
        List<Map<String, Object>> list = voucherQueryMapper.selectPage(voucherNo, dateFrom, dateTo,
                sourceType, entryKind, reviewStatus, effectiveStatus,
                (safePage - 1) * safeSize, safeSize);
        Map<String, Object> result = new HashMap<>();
        result.put("total", total);
        result.put("page", safePage);
        result.put("pageSize", safeSize);
        result.put("list", list);
        return result;
    }

    /**
     * 凭证明细（含冲销双向穿透：冲销凭证回链原凭证号；原凭证回链有效红冲凭证号）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long voucherId) {
        var voucher = voucherMapper.selectById(voucherId)
                .orElseThrow(() -> BizException.notFound("POST_VOUCHER_NOT_FOUND", "凭证不存在：" + voucherId));
        Map<String, Object> detail = new HashMap<>();
        detail.put("id", voucher.id());
        detail.put("voucherNo", voucher.voucherNo());
        detail.put("voucherFamily", voucher.voucherFamily().name());
        detail.put("accountingDate", voucher.accountingDate().toString());
        detail.put("sourceType", voucher.sourceType().name());
        detail.put("reviewStatus", voucher.reviewStatus().name());
        detail.put("effectiveStatus", voucher.effectiveStatus().name());
        detail.put("reversalStatus", voucher.reversalStatus().name());
        detail.put("entryKind", voucher.entryKind().name());
        detail.put("summary", voucher.summary());
        detail.put("batchId", voucher.batchId());
        detail.put("rowVersion", voucher.rowVersion());
        // 冲销穿透（双向）：冲销凭证 → 原凭证；原凭证 → 有效红冲凭证
        if (voucher.reversalOfVoucherId() != null) {
            var original = voucherMapper.selectById(voucher.reversalOfVoucherId()).orElse(null);
            detail.put("originalVoucherId", voucher.reversalOfVoucherId());
            detail.put("originalVoucherNo", original == null ? null : original.voucherNo());
        }
        String reversalNo = voucherQueryMapper.selectActiveReversalVoucherNo(voucherId);
        if (reversalNo != null) {
            detail.put("reversalVoucherNo", reversalNo);
        }
        // 手工凭证回填（P4-11）：凭证表引用（动态字段渲染）/币种/驳回原因/附件列表（11FE 回显）
        // 系统凭证两列全 NULL 时 MyBatis 返回 null（returnInstanceForEmptyRow 默认关闭），需防护
        var extras = voucherQueryMapper.selectExtras(voucherId);
        detail.put("voucherTemplateId", extras == null ? null : extras.get("voucher_template_id"));
        detail.put("rejectReason", extras == null ? null : extras.get("reject_reason"));
        var entries = entryLineMapper.selectByVoucherId(voucherId);
        detail.put("currency", entries.isEmpty() ? null : entries.get(0).currency());
        detail.put("attachments", attachmentService
                .listByObject("voucher", String.valueOf(voucherId)).stream()
                .map(a -> Map.of("attachmentId", a.getId(), "fileName", a.getFileName(),
                        "sizeBytes", a.getSizeBytes()))
                .toList());
        return detail;
    }

    /**
     * 分录明细（科目快照/方向/金额/币种；金额按方向承载符号，负数为红冲行）。
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> entries(Long voucherId) {
        voucherMapper.selectById(voucherId)
                .orElseThrow(() -> BizException.notFound("POST_VOUCHER_NOT_FOUND", "凭证不存在：" + voucherId));
        return entryLineMapper.selectByVoucherId(voucherId).stream()
                .map(l -> {
                    Map<String, Object> row = new HashMap<>();
                    row.put("lineNo", l.lineNo());
                    row.put("subjectId", l.subjectId());
                    row.put("subjectCode", l.subjectCode());
                    row.put("subjectName", l.subjectName());
                    row.put("direction", l.direction().name());
                    row.put("amount", l.amount().toPlainString());
                    row.put("currency", l.currency());
                    row.put("attrs", l.attrs());
                    return row;
                })
                .toList();
    }

    private void requireSpan(LocalDate dateFrom, LocalDate dateTo) {
        if (dateFrom != null && dateTo != null
                && dateTo.toEpochDay() - dateFrom.toEpochDay() >= MAX_SPAN_DAYS) {
            throw BizException.badRequest("POST_QUERY_SPAN_TOO_LARGE",
                    "查询日期跨度最多 31 天（§4.2）：" + dateFrom + " ~ " + dateTo);
        }
    }
}
