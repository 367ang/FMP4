package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.VoucherTemplateCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldResponse;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldUpdateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateResponse;
import com.fmp.accounting.masterdata.api.VoucherTemplateUpdateRequest;
import com.fmp.accounting.masterdata.domain.VoucherTemplate;
import com.fmp.accounting.masterdata.domain.VoucherTemplateField;
import com.fmp.accounting.masterdata.infra.VoucherTemplateFieldMapper;
import com.fmp.accounting.masterdata.infra.VoucherTemplateMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * 凭证表用例（P2-04）：头 CRUD + 字段行 CRUD。
 *
 * <p>凭证表定义一张凭证所包含的字段项目及属性（类型、必输、长度、精度、汇总方式、反冲标识），
 * 是下游会计引擎配置的基础（概要设计 §7.3 / PRD §4.1）。
 *
 * <p>{@code status} 复用 rule 模块 ConfigStatus 字符串值（DRAFT/FROZEN/DISABLED）；
 * 头行更新均携带 {@code rowVersion} 乐观锁，冲突 409（概要设计 §10.1 / 账务红线第 5 条）。
 */
@Service
public class VoucherTemplateService {

    /** 配置状态三值（与 rule 模块 ConfigStatus 一致） */
    private static final Set<String> STATUSES = Set.of("DRAFT", "FROZEN", "DISABLED");

    private static final String DEFAULT_STATUS = "DRAFT";

    private final VoucherTemplateMapper voucherTemplateMapper;
    private final VoucherTemplateFieldMapper voucherTemplateFieldMapper;

    public VoucherTemplateService(VoucherTemplateMapper voucherTemplateMapper,
                                  VoucherTemplateFieldMapper voucherTemplateFieldMapper) {
        this.voucherTemplateMapper = voucherTemplateMapper;
        this.voucherTemplateFieldMapper = voucherTemplateFieldMapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<VoucherTemplateResponse> page(String codeLike, String nameLike, PageRequest pageRequest) {
        long total = voucherTemplateMapper.count(codeLike, nameLike);
        var list = voucherTemplateMapper
                .selectPage(codeLike, nameLike, pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(VoucherTemplateService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    @Transactional(readOnly = true)
    public VoucherTemplateResponse get(Long id) {
        return toResponse(requireTemplateExists(id));
    }

    /**
     * 创建凭证表：{@code status} 缺省 DRAFT，显式提供时限定三值；{@code code} 全局唯一
     * （先查后插，数据库唯一索引兜底并发）。
     */
    @Transactional
    public VoucherTemplateResponse create(VoucherTemplateCreateRequest request) {
        validatePeriod(request.effectiveFrom(), request.effectiveTo());
        String status = request.status() == null ? DEFAULT_STATUS : request.status();
        if (!STATUSES.contains(status)) {
            throw BizException.badRequest("MD_VOUCHER_TEMPLATE_INVALID_STATUS",
                    "status 须为 DRAFT/FROZEN/DISABLED 之一：" + status);
        }
        if (voucherTemplateMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("MD_VOUCHER_TEMPLATE_CODE_DUPLICATED",
                    "凭证表编码已存在：" + request.code());
        }

        try {
            var template = new VoucherTemplate(null, request.code(), request.name(), request.description(),
                    status, request.effectiveFrom(), request.effectiveTo(), null, null, null);
            voucherTemplateMapper.insert(template);
            return toResponse(voucherTemplateMapper.selectByCode(request.code()).orElseThrow());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突，不再访问数据库
            throw BizException.conflict("MD_VOUCHER_TEMPLATE_CODE_DUPLICATED",
                    "凭证表编码已存在：" + request.code());
        }
    }

    /**
     * 更新凭证表：乐观锁 {@code rowVersion} 条件更新（冲突 409）；改编码时校验新编码未被占用。
     */
    @Transactional
    public VoucherTemplateResponse update(Long id, VoucherTemplateUpdateRequest request) {
        var existing = requireTemplateExists(id);
        validatePeriod(request.effectiveFrom(), request.effectiveTo());
        if (!STATUSES.contains(request.status())) {
            throw BizException.badRequest("MD_VOUCHER_TEMPLATE_INVALID_STATUS",
                    "status 须为 DRAFT/FROZEN/DISABLED 之一：" + request.status());
        }

        // 改编码且与其他记录冲突：先查后改（唯一违例会中止事务，须提前判定）
        if (!existing.code().equals(request.code())) {
            var byCode = voucherTemplateMapper.selectByCode(request.code());
            if (byCode.isPresent() && !byCode.get().id().equals(id)) {
                throw BizException.conflict("MD_VOUCHER_TEMPLATE_CODE_DUPLICATED",
                        "凭证表编码已存在：" + request.code());
            }
        }

        var updated = new VoucherTemplate(id, request.code(), request.name(), request.description(),
                request.status(), request.effectiveFrom(), request.effectiveTo(), request.rowVersion(), null, null);
        int rows = voucherTemplateMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("MD_VOUCHER_TEMPLATE_VERSION_CONFLICT",
                    "凭证表已被其他操作更新，请刷新后重试");
        }
        return toResponse(requireTemplateExists(id));
    }

    /**
     * 删除凭证表：先删字段行再删头（PRD §4.1「删除当前凭证表，包括其定义信息」）。
     * 被会计分类引用后的删除保护在 P2 后续（引用约束）补齐。
     */
    @Transactional
    public void delete(Long id) {
        requireTemplateExists(id);
        voucherTemplateFieldMapper.deleteByTemplateId(id);
        voucherTemplateMapper.deleteById(id);
    }

    // ===== 字段行子资源 =====

    @Transactional(readOnly = true)
    public List<VoucherTemplateFieldResponse> listFields(Long templateId) {
        requireTemplateExists(templateId);
        return voucherTemplateFieldMapper.selectByTemplateId(templateId).stream()
                .map(VoucherTemplateService::toFieldResponse)
                .toList();
    }

    /**
     * 新增字段行：同凭证表内 {@code fieldCode} 唯一（数据库唯一索引兜底并发）。
     */
    @Transactional
    public VoucherTemplateFieldResponse addField(Long templateId, VoucherTemplateFieldCreateRequest request) {
        requireTemplateExists(templateId);

        if (voucherTemplateFieldMapper.selectByTemplateIdAndFieldCode(templateId, request.fieldCode()).isPresent()) {
            throw BizException.conflict("MD_VOUCHER_TEMPLATE_FIELD_CODE_DUPLICATED",
                    "字段编码已存在：" + request.fieldCode());
        }

        try {
            var field = new VoucherTemplateField(null, templateId, request.fieldCode(), request.fieldName(),
                    request.fieldType(), request.required() != null && request.required(), request.length(),
                    request.precision(), request.summaryMethod(),
                    request.reversalFlag() != null && request.reversalFlag(),
                    request.displayOrder() == null ? 0 : request.displayOrder(), null, null, null);
            voucherTemplateFieldMapper.insert(field);
            return toFieldResponse(voucherTemplateFieldMapper
                    .selectByTemplateIdAndFieldCode(templateId, request.fieldCode()).orElseThrow());
        } catch (DuplicateKeyException e) {
            throw BizException.conflict("MD_VOUCHER_TEMPLATE_FIELD_CODE_DUPLICATED",
                    "字段编码已存在：" + request.fieldCode());
        }
    }

    /**
     * 更新字段行：乐观锁 {@code rowVersion} 条件更新（冲突 409）；改字段编码时校验新编码未被占用。
     */
    @Transactional
    public VoucherTemplateFieldResponse updateField(Long templateId, Long fieldId,
                                                    VoucherTemplateFieldUpdateRequest request) {
        requireTemplateExists(templateId);
        var existing = requireFieldExists(templateId, fieldId);

        if (!existing.fieldCode().equals(request.fieldCode())) {
            var byCode = voucherTemplateFieldMapper
                    .selectByTemplateIdAndFieldCode(templateId, request.fieldCode());
            if (byCode.isPresent() && !byCode.get().id().equals(fieldId)) {
                throw BizException.conflict("MD_VOUCHER_TEMPLATE_FIELD_CODE_DUPLICATED",
                        "字段编码已存在：" + request.fieldCode());
            }
        }

        var updated = new VoucherTemplateField(fieldId, templateId, request.fieldCode(), request.fieldName(),
                request.fieldType(), request.required() != null && request.required(), request.length(),
                request.precision(), request.summaryMethod(),
                request.reversalFlag() != null && request.reversalFlag(),
                request.displayOrder() == null ? existing.displayOrder() : request.displayOrder(),
                request.rowVersion(), null, null);
        int rows = voucherTemplateFieldMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("MD_VOUCHER_TEMPLATE_FIELD_VERSION_CONFLICT",
                    "字段行已被其他操作更新，请刷新后重试");
        }
        return toFieldResponse(requireFieldExists(templateId, fieldId));
    }

    @Transactional
    public void deleteField(Long templateId, Long fieldId) {
        requireTemplateExists(templateId);
        requireFieldExists(templateId, fieldId);
        voucherTemplateFieldMapper.deleteById(fieldId);
    }

    // ===== 私有辅助 =====

    private VoucherTemplate requireTemplateExists(Long id) {
        return voucherTemplateMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("MD_VOUCHER_TEMPLATE_NOT_FOUND",
                        "凭证表不存在：id=" + id));
    }

    private VoucherTemplateField requireFieldExists(Long templateId, Long fieldId) {
        var field = voucherTemplateFieldMapper.selectById(fieldId);
        if (field.isEmpty() || !field.get().templateId().equals(templateId)) {
            throw BizException.notFound("MD_VOUCHER_TEMPLATE_FIELD_NOT_FOUND",
                    "字段行不存在：templateId=" + templateId + ", fieldId=" + fieldId);
        }
        return field.get();
    }

    private static void validatePeriod(LocalDate effectiveFrom, LocalDate effectiveTo) {
        if (effectiveFrom != null && effectiveTo != null && !effectiveFrom.isBefore(effectiveTo)) {
            throw BizException.badRequest("MD_VOUCHER_TEMPLATE_INVALID_PERIOD",
                    "有效期须满足 effectiveFrom < effectiveTo");
        }
    }

    private static VoucherTemplateResponse toResponse(VoucherTemplate template) {
        return new VoucherTemplateResponse(template.id(), template.code(), template.name(),
                template.description(), template.status(), template.effectiveFrom(), template.effectiveTo(),
                template.rowVersion(), template.createdAt(), template.updatedAt());
    }

    private static VoucherTemplateFieldResponse toFieldResponse(VoucherTemplateField field) {
        return new VoucherTemplateFieldResponse(field.id(), field.templateId(), field.fieldCode(),
                field.fieldName(), field.fieldType(), field.required(), field.length(), field.precision(),
                field.summaryMethod(), field.reversalFlag(), field.displayOrder(), field.rowVersion(),
                field.createdAt(), field.updatedAt());
    }
}
