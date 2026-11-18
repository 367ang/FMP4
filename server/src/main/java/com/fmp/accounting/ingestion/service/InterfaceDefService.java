package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.api.InterfaceDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceDefResponse;
import com.fmp.accounting.ingestion.api.InterfaceDefUpdateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefResponse;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefUpdateRequest;
import com.fmp.accounting.ingestion.domain.InterfaceDef;
import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceFieldDefMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 接口定义用例（P3-05 头 CRUD + 字段行 CRUD）。
 *
 * <p>管理员维护接口头、行字段及业务唯一键，形成可发布的接口草稿（概要设计 §7.3 / §11.3）。
 * 业务唯一键由字段行的 {@code uniqueKeyFlag/uniqueKeyOrder} 声明，
 * 按 {@link com.fmp.accounting.ingestion.domain.SourceRecordKeyBuilder} 拼接确定的
 * {@code source_record_key}（概要设计 §7.6 第 7 条）。
 *
 * <p>{@code status} 复用 rule 模块 ConfigStatus 字符串值（DRAFT/FROZEN/DISABLED）；
 * 一期仅 DRAFT 草稿可编辑（FROZEN 语义为已发布、内容不可变，账务红线第 5 条），
 * 发布流转归后续票；头行更新均携带 {@code rowVersion} 乐观锁，冲突 409（概要设计 §10.1）。
 */
@Service
public class InterfaceDefService {

    /** 配置状态缺省值：创建一律 DRAFT，状态由发布/停用专用端点变更（账务红线第 5 条） */
    private static final String DEFAULT_STATUS = "DRAFT";

    /** 头/行范围两值（概要设计 §7.3：头行结构） */
    private static final Set<String> SCOPES = Set.of("HEADER", "LINE");

    /** 字段值类型五值（概要设计 §7.3，与 voucher_template_field 一致） */
    private static final Set<String> FIELD_TYPES = Set.of("CHAR", "NUMBER", "DECIMAL", "DATE", "BOOLEAN");

    private final InterfaceDefMapper interfaceDefMapper;
    private final InterfaceFieldDefMapper interfaceFieldDefMapper;

    public InterfaceDefService(InterfaceDefMapper interfaceDefMapper,
                               InterfaceFieldDefMapper interfaceFieldDefMapper) {
        this.interfaceDefMapper = interfaceDefMapper;
        this.interfaceFieldDefMapper = interfaceFieldDefMapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<InterfaceDefResponse> page(String codeLike, String nameLike, PageRequest pageRequest) {
        long total = interfaceDefMapper.count(codeLike, nameLike);
        var list = interfaceDefMapper
                .selectPage(codeLike, nameLike, pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(InterfaceDefService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    @Transactional(readOnly = true)
    public InterfaceDefResponse get(Long id) {
        return toResponse(requireInterfaceExists(id));
    }

    /**
     * 创建接口：一律 DRAFT（状态由发布/停用专用端点变更，账务红线第 5 条）；
     * 同一 {@code requestId} 重放返回首次创建结果（概要设计 §10.1，数据库部分唯一索引兜底并发）；
     * {@code code} 全局唯一（先查后插，数据库唯一索引兜底并发）。
     */
    @Transactional
    public InterfaceDefResponse create(InterfaceDefCreateRequest request) {
        var existing = interfaceDefMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            // 幂等重放：同一 requestId 返回首次创建结果
            return toResponse(existing.get());
        }
        if (interfaceDefMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("ING_INTERFACE_CODE_DUPLICATED",
                    "接口编码已存在：" + request.code());
        }

        try {
            var interfaceDef = new InterfaceDef(null, request.code(), request.name(),
                    blankToNull(request.description()), DEFAULT_STATUS, request.requestId(), null, null, null);
            interfaceDefMapper.insert(interfaceDef);
            return toResponse(interfaceDefMapper.selectByCode(request.code()).orElseThrow());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突，不再访问数据库
            throw BizException.conflict("ING_INTERFACE_CODE_DUPLICATED",
                    "接口编码已存在：" + request.code());
        }
    }

    /**
     * 更新接口：仅 DRAFT 可编辑（FROZEN 语义为已发布、内容不可变，账务红线第 5 条）；
     * 乐观锁 {@code rowVersion} 条件更新（冲突 409）；改编码时校验新编码未被占用。
     */
    @Transactional
    public InterfaceDefResponse update(Long id, InterfaceDefUpdateRequest request) {
        var existing = requireInterfaceExists(id);
        requireDraftForUpdate(existing.status());
        if (!existing.code().equals(request.code())) {
            var byCode = interfaceDefMapper.selectByCode(request.code());
            if (byCode.isPresent() && !byCode.get().id().equals(id)) {
                throw BizException.conflict("ING_INTERFACE_CODE_DUPLICATED",
                        "接口编码已存在：" + request.code());
            }
        }

        var updated = new InterfaceDef(id, request.code(), request.name(),
                blankToNull(request.description()), existing.status(), existing.requestId(),
                request.rowVersion(), null, null);
        int rows = interfaceDefMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("ING_INTERFACE_VERSION_CONFLICT",
                    "接口已被其他操作更新，请刷新后重试");
        }
        return toResponse(requireInterfaceExists(id));
    }

    /**
     * 删除接口：先删字段行再删头。被数据规则等下游引用后的删除保护在后续票补齐。
     */
    @Transactional
    public void delete(Long id) {
        requireInterfaceExists(id);
        interfaceFieldDefMapper.deleteByInterfaceId(id);
        interfaceDefMapper.deleteById(id);
    }

    // ===== 字段行子资源 =====

    @Transactional(readOnly = true)
    public List<InterfaceFieldDefResponse> listFields(Long interfaceId) {
        requireInterfaceExists(interfaceId);
        return interfaceFieldDefMapper.selectByInterfaceId(interfaceId).stream()
                .map(InterfaceDefService::toFieldResponse)
                .toList();
    }

    /**
     * 新增字段行：同接口内 {@code fieldCode} 唯一、参与业务唯一键的
     * {@code uniqueKeyOrder} 唯一（数据库唯一索引兜底并发）。
     * 父接口非 DRAFT（已发布内容不可变）时拒绝 409（账务红线第 5 条）。
     */
    @Transactional
    public InterfaceFieldDefResponse addField(Long interfaceId, InterfaceFieldDefCreateRequest request) {
        var interfaceDef = requireInterfaceExists(interfaceId);
        requireDraftForUpdate(interfaceDef.status());
        FieldPayload payload = payloadOf(request);
        validateField(payload);

        if (interfaceFieldDefMapper.selectByInterfaceIdAndFieldCode(interfaceId, payload.fieldCode()).isPresent()) {
            throw BizException.conflict("ING_INTERFACE_FIELD_CODE_DUPLICATED",
                    "字段编码已存在：" + payload.fieldCode());
        }
        requireUniqueKeyOrderFree(interfaceId, payload.uniqueKeyOrder(), null);

        try {
            var field = new InterfaceFieldDef(null, interfaceId, payload.fieldCode(), payload.fieldName(),
                    payload.scope(), payload.fieldType(), payload.required(), payload.length(),
                    payload.precision(), blankToNull(payload.valueSetCode()), payload.uniqueKeyFlag(),
                    payload.uniqueKeyOrder(), payload.displayOrder() == null ? 0 : payload.displayOrder(),
                    null, null, null);
            interfaceFieldDefMapper.insert(field);
            return toFieldResponse(interfaceFieldDefMapper
                    .selectByInterfaceIdAndFieldCode(interfaceId, payload.fieldCode()).orElseThrow());
        } catch (DuplicateKeyException e) {
            throw fieldDuplicateKeyConflict(payload, e);
        }
    }

    /**
     * 更新字段行：乐观锁 {@code rowVersion} 条件更新（冲突 409）；改字段编码/唯一键序号时校验未被占用。
     * 父接口非 DRAFT（已发布内容不可变）时拒绝 409（账务红线第 5 条）。
     */
    @Transactional
    public InterfaceFieldDefResponse updateField(Long interfaceId, Long fieldId,
                                                 InterfaceFieldDefUpdateRequest request) {
        var interfaceDef = requireInterfaceExists(interfaceId);
        requireDraftForUpdate(interfaceDef.status());
        var existing = requireFieldExists(interfaceId, fieldId);
        FieldPayload payload = payloadOf(request);
        validateField(payload);

        if (!existing.fieldCode().equals(payload.fieldCode())) {
            var byCode = interfaceFieldDefMapper
                    .selectByInterfaceIdAndFieldCode(interfaceId, payload.fieldCode());
            if (byCode.isPresent() && !byCode.get().id().equals(fieldId)) {
                throw BizException.conflict("ING_INTERFACE_FIELD_CODE_DUPLICATED",
                        "字段编码已存在：" + payload.fieldCode());
            }
        }
        requireUniqueKeyOrderFree(interfaceId, payload.uniqueKeyOrder(), fieldId);

        var updated = new InterfaceFieldDef(fieldId, interfaceId, payload.fieldCode(), payload.fieldName(),
                payload.scope(), payload.fieldType(), payload.required(), payload.length(),
                payload.precision(), blankToNull(payload.valueSetCode()), payload.uniqueKeyFlag(),
                payload.uniqueKeyOrder(), payload.displayOrder() == null ? existing.displayOrder() : payload.displayOrder(),
                request.rowVersion(), null, null);
        int rows = interfaceFieldDefMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("ING_INTERFACE_FIELD_VERSION_CONFLICT",
                    "字段行已被其他操作更新，请刷新后重试");
        }
        return toFieldResponse(requireFieldExists(interfaceId, fieldId));
    }

    @Transactional
    public void deleteField(Long interfaceId, Long fieldId) {
        var interfaceDef = requireInterfaceExists(interfaceId);
        requireDraftForUpdate(interfaceDef.status());
        requireFieldExists(interfaceId, fieldId);
        interfaceFieldDefMapper.deleteById(fieldId);
    }

    // ===== 私有辅助 =====

    private InterfaceDef requireInterfaceExists(Long id) {
        return interfaceDefMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("ING_INTERFACE_NOT_FOUND",
                        "接口不存在：id=" + id));
    }

    private InterfaceFieldDef requireFieldExists(Long interfaceId, Long fieldId) {
        var field = interfaceFieldDefMapper.selectById(fieldId);
        if (field.isEmpty() || !field.get().interfaceId().equals(interfaceId)) {
            throw BizException.notFound("ING_INTERFACE_FIELD_NOT_FOUND",
                    "字段行不存在：interfaceId=" + interfaceId + ", fieldId=" + fieldId);
        }
        return field.get();
    }

    /** 仅 DRAFT 可编辑：已发布（FROZEN）或已停用内容不可变，一律 409（账务红线第 5 条） */
    private static void requireDraftForUpdate(String status) {
        if (!DEFAULT_STATUS.equals(status)) {
            throw BizException.conflict("ING_INTERFACE_FROZEN",
                    "接口仅 DRAFT 状态可更新（已发布内容不可变），当前状态：" + status);
        }
    }

    /** 业务唯一键序号占用预检：参与组合的字段序号接口内唯一（数据库部分唯一索引兜底并发） */
    private void requireUniqueKeyOrderFree(Long interfaceId, Integer uniqueKeyOrder, Long excludeFieldId) {
        if (uniqueKeyOrder == null) {
            return;
        }
        boolean taken = interfaceFieldDefMapper.selectByInterfaceId(interfaceId).stream()
                .anyMatch(field -> Boolean.TRUE.equals(field.uniqueKeyFlag())
                        && uniqueKeyOrder.equals(field.uniqueKeyOrder())
                        && !field.id().equals(excludeFieldId));
        if (taken) {
            throw BizException.conflict("ING_INTERFACE_FIELD_UNIQUE_KEY_ORDER_DUPLICATED",
                    "业务唯一键序号已被占用：" + uniqueKeyOrder);
        }
    }

    /**
     * 并发兜底：按违反的唯一索引转语义化冲突（事务已中止，不再访问数据库）。
     */
    private static BizException fieldDuplicateKeyConflict(FieldPayload payload, DuplicateKeyException e) {
        if (payload.uniqueKeyOrder() != null && String.valueOf(e.getMessage()).contains("unique_key_order")) {
            return BizException.conflict("ING_INTERFACE_FIELD_UNIQUE_KEY_ORDER_DUPLICATED",
                    "业务唯一键序号已被占用：" + payload.uniqueKeyOrder());
        }
        return BizException.conflict("ING_INTERFACE_FIELD_CODE_DUPLICATED",
                "字段编码已存在：" + payload.fieldCode());
    }

    /**
     * 字段行保存校验（概要设计 §11.3：接口层按类型、必输、长度、枚举校验）：
     * 汇总全部错误明细（字段行 fieldCode + 规则码 + 描述），
     * 由 {@link BizException#unprocessable} 携带进统一错误体 {@code details.errors}。
     */
    private static void validateField(FieldPayload payload) {
        List<Map<String, String>> errors = new ArrayList<>();

        // 头/行范围两值兜底（Controller 层 @Pattern 已拦，此处覆盖 service 直连）
        if (payload.scope() == null || !SCOPES.contains(payload.scope())) {
            errors.add(fieldError(payload.fieldCode(), "SCOPE_INVALID",
                    "scope 须为 HEADER/LINE 之一：" + payload.scope()));
        }

        // 值类型五值兜底（Controller 层 @Pattern 已拦，此处覆盖 service 直连）
        String fieldType = payload.fieldType();
        if (fieldType == null || !FIELD_TYPES.contains(fieldType)) {
            errors.add(fieldError(payload.fieldCode(), "FIELD_TYPE_INVALID",
                    "fieldType 须为 CHAR/NUMBER/DECIMAL/DATE/BOOLEAN 之一：" + fieldType));
        } else {
            switch (fieldType) {
                case "DECIMAL" -> {
                    if (payload.precision() == null) {
                        errors.add(fieldError(payload.fieldCode(), "DECIMAL_PRECISION_REQUIRED",
                                "DECIMAL 类型字段须配置精度 precision"));
                    }
                }
                case "NUMBER" -> {
                    if (payload.length() == null || payload.length() <= 0) {
                        errors.add(fieldError(payload.fieldCode(), "NUMBER_LENGTH_REQUIRED",
                                "NUMBER 类型字段长度 length 须大于 0"));
                    }
                }
                case "CHAR" -> {
                    if (payload.length() == null || payload.length() <= 0) {
                        errors.add(fieldError(payload.fieldCode(), "CHAR_LENGTH_REQUIRED",
                                "CHAR 类型字段长度 length 须大于 0"));
                    }
                }
                // DATE/BOOLEAN 忽略长度精度（与 voucher_template_field 一致）
                default -> {
                }
            }
            // 枚举值集仅 CHAR 类型可配置（NUMBER/DECIMAL/DATE/BOOLEAN 无枚举语义）
            if (!isBlank(payload.valueSetCode()) && !"CHAR".equals(fieldType)) {
                errors.add(fieldError(payload.fieldCode(), "VALUE_SET_CODE_TYPE_INVALID",
                        "枚举值集仅 CHAR 类型字段可配置：" + payload.valueSetCode()));
            }
        }

        // 业务唯一键：参与组合时序号必填（1 起）
        if (payload.uniqueKeyFlag() && (payload.uniqueKeyOrder() == null || payload.uniqueKeyOrder() <= 0)) {
            errors.add(fieldError(payload.fieldCode(), "UNIQUE_KEY_ORDER_REQUIRED",
                    "参与业务唯一键的字段须配置序号 uniqueKeyOrder（1 起）"));
        }

        if (!errors.isEmpty()) {
            throw BizException.unprocessable("ING_INTERFACE_FIELD_INVALID",
                    "接口字段行校验失败", Map.of("errors", errors));
        }
    }

    private static Map<String, String> fieldError(String fieldCode, String rule, String message) {
        return Map.of("fieldCode", fieldCode == null ? "" : fieldCode,
                "rule", rule, "message", message);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value;
    }

    /** 字段行负载（创建/更新命令公共字段归一：布尔缺省 false、不参与唯一键时序号置空） */
    private record FieldPayload(String fieldCode,
                                String fieldName,
                                String scope,
                                String fieldType,
                                boolean required,
                                Integer length,
                                Integer precision,
                                String valueSetCode,
                                boolean uniqueKeyFlag,
                                Integer uniqueKeyOrder,
                                Integer displayOrder) {

        static FieldPayload of(String fieldCode, String fieldName, String scope, String fieldType,
                               Boolean required, Integer length, Integer precision, String valueSetCode,
                               Boolean uniqueKeyFlag, Integer uniqueKeyOrder, Integer displayOrder) {
            boolean flag = Boolean.TRUE.equals(uniqueKeyFlag);
            return new FieldPayload(fieldCode, fieldName, scope, fieldType,
                    Boolean.TRUE.equals(required), length, precision, valueSetCode,
                    flag, flag ? uniqueKeyOrder : null, displayOrder);
        }
    }

    private static FieldPayload payloadOf(InterfaceFieldDefCreateRequest request) {
        return FieldPayload.of(request.fieldCode(), request.fieldName(), request.scope(), request.fieldType(),
                request.required(), request.length(), request.precision(), request.valueSetCode(),
                request.uniqueKeyFlag(), request.uniqueKeyOrder(), request.displayOrder());
    }

    private static FieldPayload payloadOf(InterfaceFieldDefUpdateRequest request) {
        return FieldPayload.of(request.fieldCode(), request.fieldName(), request.scope(), request.fieldType(),
                request.required(), request.length(), request.precision(), request.valueSetCode(),
                request.uniqueKeyFlag(), request.uniqueKeyOrder(), request.displayOrder());
    }

    private static InterfaceDefResponse toResponse(InterfaceDef interfaceDef) {
        return new InterfaceDefResponse(interfaceDef.id(), interfaceDef.code(), interfaceDef.name(),
                interfaceDef.description(), interfaceDef.status(), interfaceDef.rowVersion(),
                interfaceDef.createdAt(), interfaceDef.updatedAt());
    }

    private static InterfaceFieldDefResponse toFieldResponse(InterfaceFieldDef field) {
        return new InterfaceFieldDefResponse(field.id(), field.interfaceId(), field.fieldCode(),
                field.fieldName(), field.scope(), field.fieldType(), field.required(), field.length(),
                field.precision(), field.valueSetCode(), field.uniqueKeyFlag(), field.uniqueKeyOrder(),
                field.displayOrder(), field.rowVersion(), field.createdAt(), field.updatedAt());
    }
}
