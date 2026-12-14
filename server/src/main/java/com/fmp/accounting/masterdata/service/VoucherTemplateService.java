package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.VoucherTemplateCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldResponse;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldUpdateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateResponse;
import com.fmp.accounting.masterdata.api.VoucherTemplateStatusRequest;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 凭证表用例（P2-04 头 CRUD + 字段行 CRUD；P2-09 保存校验与有效期）。
 *
 * <p>凭证表定义一张凭证所包含的字段项目及属性（类型、必输、长度、精度、汇总方式、反冲标识），
 * 是下游会计引擎配置的基础（概要设计 §7.3 / PRD §4.1）。
 *
 * <p>{@code status} 复用 rule 模块 ConfigStatus 字符串值（DRAFT/FROZEN/DISABLED）；
 * 头行更新均携带 {@code rowVersion} 乐观锁，冲突 409（概要设计 §10.1 / 账务红线第 5 条）。
 */
@Service
public class VoucherTemplateService {

    /** 配置状态缺省值：创建一律 DRAFT，状态由冻结/解冻专用端点变更（账务红线第 5 条） */
    private static final String DEFAULT_STATUS = "DRAFT";

    /** 字段值类型五值（概要设计 §7.3：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN） */
    private static final Set<String> FIELD_TYPES = Set.of("CHAR", "NUMBER", "DECIMAL", "DATE", "BOOLEAN");

    /** 汇总方式枚举：SUM（累加）/ NONE（分组/不汇总） */
    private static final Set<String> SUMMARY_METHODS = Set.of("SUM", "NONE");

    private final VoucherTemplateMapper voucherTemplateMapper;
    private final VoucherTemplateFieldMapper voucherTemplateFieldMapper;

    public VoucherTemplateService(VoucherTemplateMapper voucherTemplateMapper,
                                  VoucherTemplateFieldMapper voucherTemplateFieldMapper) {
        this.voucherTemplateMapper = voucherTemplateMapper;
        this.voucherTemplateFieldMapper = voucherTemplateFieldMapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<VoucherTemplateResponse> page(String codeLike, String nameLike,
                                                      String sortField, String sortOrder, PageRequest pageRequest) {
        long total = voucherTemplateMapper.count(codeLike, nameLike);
        var list = voucherTemplateMapper
                .selectPage(codeLike, nameLike, sortField, sortOrder, pageRequest.getPageSize(), pageRequest.offset())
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
     * 创建凭证表：一律 DRAFT（状态由冻结/解冻专用端点变更，账务红线第 5 条）；
     * 同一 {@code requestId} 重放返回首次创建结果（概要设计 §10.1，数据库部分唯一索引兜底并发）；
     * {@code code} 全局唯一（先查后插，数据库唯一索引兜底并发）。
     */
    @Transactional
    public VoucherTemplateResponse create(VoucherTemplateCreateRequest request) {
        validatePeriod(request.effectiveFrom(), request.effectiveTo());
        var existing = voucherTemplateMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            // 幂等重放：同一 requestId 返回首次创建结果
            return toResponse(existing.get());
        }
        if (voucherTemplateMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("MD_VOUCHER_TEMPLATE_CODE_DUPLICATED",
                    "凭证表编码已存在：" + request.code());
        }

        try {
            var template = new VoucherTemplate(null, request.code(), request.name(), request.description(),
                    DEFAULT_STATUS, request.effectiveFrom(), request.effectiveTo(), request.requestId(),
                    null, null, null);
            voucherTemplateMapper.insert(template);
            return toResponse(voucherTemplateMapper.selectByCode(request.code()).orElseThrow());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突，不再访问数据库
            throw BizException.conflict("MD_VOUCHER_TEMPLATE_CODE_DUPLICATED",
                    "凭证表编码已存在：" + request.code());
        }
    }

    /**
     * 更新凭证表：仅 DRAFT 可编辑（FROZEN 内容不可变，账务红线第 5 条）；
     * 乐观锁 {@code rowVersion} 条件更新（冲突 409）；改编码时校验新编码未被占用。
     */
    @Transactional
    public VoucherTemplateResponse update(Long id, VoucherTemplateUpdateRequest request) {
        var existing = requireTemplateExists(id);
        requireDraftForUpdate(existing.status(), "MD_VOUCHER_TEMPLATE_FROZEN", "凭证表");
        validatePeriod(request.effectiveFrom(), request.effectiveTo());

        // 改编码且与其他记录冲突：先查后改（唯一违例会中止事务，须提前判定）
        if (!existing.code().equals(request.code())) {
            var byCode = voucherTemplateMapper.selectByCode(request.code());
            if (byCode.isPresent() && !byCode.get().id().equals(id)) {
                throw BizException.conflict("MD_VOUCHER_TEMPLATE_CODE_DUPLICATED",
                        "凭证表编码已存在：" + request.code());
            }
        }

        var updated = new VoucherTemplate(id, request.code(), request.name(), request.description(),
                existing.status(), request.effectiveFrom(), request.effectiveTo(), existing.requestId(),
                request.rowVersion(), null, null);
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
     * 父凭证表非 DRAFT（FROZEN 内容不可变）时拒绝 409（账务红线第 5 条）。
     */
    @Transactional
    public VoucherTemplateFieldResponse addField(Long templateId, VoucherTemplateFieldCreateRequest request) {
        var template = requireTemplateExists(templateId);
        requireDraftForUpdate(template.status(), "MD_VOUCHER_TEMPLATE_FROZEN", "凭证表");
        validateField(request.fieldCode(), request.fieldName(), request.fieldType(),
                request.required(), request.length(), request.precision(), request.summaryMethod());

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
     * 父凭证表非 DRAFT（FROZEN 内容不可变）时拒绝 409（账务红线第 5 条）。
     */
    @Transactional
    public VoucherTemplateFieldResponse updateField(Long templateId, Long fieldId,
                                                    VoucherTemplateFieldUpdateRequest request) {
        var template = requireTemplateExists(templateId);
        requireDraftForUpdate(template.status(), "MD_VOUCHER_TEMPLATE_FROZEN", "凭证表");
        var existing = requireFieldExists(templateId, fieldId);
        validateField(request.fieldCode(), request.fieldName(), request.fieldType(),
                request.required(), request.length(), request.precision(), request.summaryMethod());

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
        var template = requireTemplateExists(templateId);
        requireDraftForUpdate(template.status(), "MD_VOUCHER_TEMPLATE_FROZEN", "凭证表");
        requireFieldExists(templateId, fieldId);
        voucherTemplateFieldMapper.deleteById(fieldId);
    }

    // ===== 私有辅助 =====

    /**
     * 冻结凭证表（P2-04 补交付/M4 收口）：状态迁移 CAS（账务红线第 5 条）——前置 DRAFT +
     * {@code row_version} 条件更新，成功后 FROZEN 且 {@code row_version + 1}；影响行数 0 即停止——
     * 先区分版本冲突（409），否则为非法状态迁移（重复冻结、DISABLED→FROZEN 等，409）。
     * 冻结后手工凭证方可引用（{@code ManualVoucherService} 权威校验要求 FROZEN）；
     * 解冻因「被会计事件冻结快照引用」的约束语义未定暂不交付（P5 立项，极简口径）。
     */
    @Transactional
    public VoucherTemplateResponse freeze(Long id, VoucherTemplateStatusRequest request) {
        requireTemplateExists(id);
        int rows = voucherTemplateMapper.freeze(id, request.rowVersion());
        if (rows == 0) {
            var current = requireTemplateExists(id);
            if (!current.rowVersion().equals(request.rowVersion())) {
                throw BizException.conflict("MD_VOUCHER_TEMPLATE_VERSION_CONFLICT",
                        "凭证表已被其他操作更新，请刷新后重试");
            }
            throw BizException.conflict("MD_VOUCHER_TEMPLATE_INVALID_STATUS_TRANSITION",
                    "冻结仅支持 DRAFT → FROZEN，当前状态：" + current.status());
        }
        return toResponse(requireTemplateExists(id));
    }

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
        if (effectiveFrom == null) {
            throw BizException.badRequest("MD_VOUCHER_TEMPLATE_INVALID_PERIOD", "effectiveFrom 不能为空");
        }
        if (effectiveTo != null && !effectiveFrom.isBefore(effectiveTo)) {
            throw BizException.badRequest("MD_VOUCHER_TEMPLATE_INVALID_PERIOD",
                    "有效期须满足 effectiveFrom < effectiveTo");
        }
    }

    /**
     * 通用更新前置检查（账务红线第 5 条 + 概要设计 §5.2）：仅 DRAFT 可编辑，
     * FROZEN/DISABLED 内容不可变，一律 409。
     */
    private static void requireDraftForUpdate(String status, String code, String label) {
        if (!DEFAULT_STATUS.equals(status)) {
            throw BizException.conflict(code,
                    label + "仅 DRAFT 状态可更新（FROZEN 内容不可变），当前状态：" + status);
        }
    }

    /**
     * 字段行保存校验（P2-09，概要设计 §5.3「字段类型、长度和精度相容」）：
     * 汇总全部错误明细（字段行 fieldCode + 规则码 + 描述），
     * 由 {@link BizException#unprocessable} 携带进统一错误体 {@code details.errors}。
     */
    private static void validateField(String fieldCode, String fieldName, String fieldType,
                                      Boolean required, Integer length, Integer precision,
                                      String summaryMethod) {
        List<Map<String, String>> errors = new ArrayList<>();

        // 必输字段定义完整：required=true 时 fieldCode/fieldName 不能为空
        if (Boolean.TRUE.equals(required) && (isBlank(fieldCode) || isBlank(fieldName))) {
            errors.add(fieldError(fieldCode, "REQUIRED_FIELD_INCOMPLETE",
                    "必输字段定义不完整：fieldCode/fieldName 不能为空"));
        }

        // 值类型五值兜底（Controller 层 @Pattern 已拦，此处覆盖 service 直连）
        if (fieldType == null || !FIELD_TYPES.contains(fieldType)) {
            errors.add(fieldError(fieldCode, "FIELD_TYPE_INVALID",
                    "fieldType 须为 CHAR/NUMBER/DECIMAL/DATE/BOOLEAN 之一：" + fieldType));
        } else {
            switch (fieldType) {
                case "DECIMAL" -> {
                    if (precision == null) {
                        errors.add(fieldError(fieldCode, "DECIMAL_PRECISION_REQUIRED",
                                "DECIMAL 类型字段须配置精度 precision"));
                    }
                }
                case "NUMBER" -> {
                    if (length == null || length <= 0) {
                        errors.add(fieldError(fieldCode, "NUMBER_LENGTH_REQUIRED",
                                "NUMBER 类型字段长度 length 须大于 0"));
                    }
                }
                case "CHAR" -> {
                    if (length == null || length <= 0) {
                        errors.add(fieldError(fieldCode, "CHAR_LENGTH_REQUIRED",
                                "CHAR 类型字段长度 length 须大于 0"));
                    }
                }
                // DATE/BOOLEAN 忽略长度精度（概要设计 §5.3）
                default -> {
                }
            }
        }

        // 汇总方式枚举合法（SUM/NONE）
        if (summaryMethod != null && !SUMMARY_METHODS.contains(summaryMethod)) {
            errors.add(fieldError(fieldCode, "SUMMARY_METHOD_INVALID",
                    "summaryMethod 须为 SUM/NONE 之一：" + summaryMethod));
        }

        if (!errors.isEmpty()) {
            throw BizException.unprocessable("MD_VOUCHER_TEMPLATE_FIELD_INVALID",
                    "凭证表字段行校验失败", Map.of("errors", errors));
        }
    }

    private static Map<String, String> fieldError(String fieldCode, String rule, String message) {
        return Map.of("fieldCode", fieldCode == null ? "" : fieldCode,
                "rule", rule, "message", message);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * 判断两个半开区间 {@code [from1,to1)} 与 {@code [from2,to2)} 是否有交集
     * （空失效日视为正无穷，长期有效；{@code from} 为空的区间不参与判定）。
     *
     * <p>P2-09 单表模型（同 code 仅一行当前版本，历史由 rule_release 快照承载）下
     * 不接入业务路径，作为防御逻辑留用：未来若出现同配置线多版本场景（P3/P4），
     * 直接复用以判定有效期冲突。
     */
    static boolean isPeriodOverlap(LocalDate from1, LocalDate to1, LocalDate from2, LocalDate to2) {
        if (from1 == null || from2 == null) {
            return false;
        }
        LocalDate end1 = to1 == null ? LocalDate.MAX : to1;
        LocalDate end2 = to2 == null ? LocalDate.MAX : to2;
        return from1.isBefore(end2) && from2.isBefore(end1);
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
