package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.service.ValueSetReadService;
import com.fmp.accounting.rule.api.MappingDefCreateRequest;
import com.fmp.accounting.rule.api.MappingDefResponse;
import com.fmp.accounting.rule.api.MappingDefUpdateRequest;
import com.fmp.accounting.rule.api.MappingItemCreateRequest;
import com.fmp.accounting.rule.api.MappingItemResponse;
import com.fmp.accounting.rule.api.MappingItemUpdateRequest;
import com.fmp.accounting.rule.api.MappingValidationError;
import com.fmp.accounting.rule.api.MappingValidationResponse;
import com.fmp.accounting.rule.domain.MappingDef;
import com.fmp.accounting.rule.domain.MappingDefReference;
import com.fmp.accounting.rule.domain.MappingItem;
import com.fmp.accounting.rule.infra.MappingDefMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 映射定义用例（P2-12 头行 CRUD；P2-13 保存校验与 /validate）。
 *
 * <p>映射定义是数据规则/会计规则的目标字段取值构件（概要设计 §5.1：值集 → 映射 → 数据规则）；
 * 映射行逐目标字段描述取值方式（概要设计 §4.3 映射表格行编辑）。
 *
 * <p>取值方式与对应字段联动校验（P2-13 保存路径与 /validate 共用，命中返回 422 明细）：
 * <ul>
 *   <li>SOURCE：{@code sourceField} 必填；</li>
 *   <li>CONSTANT：{@code constantValue} 必填；</li>
 *   <li>VALUESET：{@code valueSetId} 必填且 {@code value_set(id)} 存在且未过期
 *       （{@code effective_to} 为空或 &gt; 今天，账务红线第 7 条）；</li>
 *   <li>CONCAT：{@code sourceField}、{@code concatOrder} 必填。</li>
 * </ul>
 * 非当前取值方式使用的字段统一落 NULL，保持数据库内容干净。
 *
 * <p>{@code status} 复用 rule 模块 ConfigStatus 字符串值（DRAFT/FROZEN/DISABLED）；
 * 头行更新均携带 {@code rowVersion} 乐观锁，冲突 409（概要设计 §10.1 / 账务红线第 5 条）。
 */
@Service
public class MappingDefService {

    /** 配置状态缺省值：创建一律 DRAFT，状态由冻结/解冻专用端点变更（账务红线第 5 条） */
    private static final String DEFAULT_STATUS = "DRAFT";

    /** 取值方式四值（概要设计 §4.3 映射表格行编辑） */
    private static final Set<String> VALUE_METHODS = Set.of("SOURCE", "CONSTANT", "VALUESET", "CONCAT");

    private final MappingDefMapper mappingDefMapper;
    private final MappingItemMapper mappingItemMapper;
    private final ValueSetReadService valueSetReadService;

    public MappingDefService(MappingDefMapper mappingDefMapper,
                             MappingItemMapper mappingItemMapper,
                             ValueSetReadService valueSetReadService) {
        this.mappingDefMapper = mappingDefMapper;
        this.mappingItemMapper = mappingItemMapper;
        this.valueSetReadService = valueSetReadService;
    }

    @Transactional(readOnly = true)
    public PageResponse<MappingDefResponse> page(String codeLike, String nameLike,
                                                 String sortField, String sortOrder, PageRequest pageRequest) {
        long total = mappingDefMapper.count(codeLike, nameLike);
        var list = mappingDefMapper
                .selectPage(codeLike, nameLike, sortField, sortOrder,
                        pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(MappingDefService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    @Transactional(readOnly = true)
    public MappingDefResponse get(Long id) {
        return toResponse(requireDefExists(id));
    }

    /**
     * 引用指定值集的映射定义清单（P2-08 值集引用约束，供 masterdata 删除前校验）。
     *
     * <p>查询由 rule 模块内部 Mapper 完成；masterdata 仅经本服务边界消费，
     * 不直接访问 rule.infra（ArchUnit 模块边界）。
     */
    @Transactional(readOnly = true)
    public List<MappingDefReference> listValueSetReferences(Long valueSetId) {
        List<MappingDefReference> references = new ArrayList<>();
        for (Long mappingId : mappingItemMapper.selectMappingIdsByValueSetId(valueSetId)) {
            mappingDefMapper.selectById(mappingId).ifPresent(def -> references.add(
                    new MappingDefReference(def.id(), def.code(), def.name(), def.rowVersion())));
        }
        return references;
    }

    /**
     * 创建映射定义：一律 DRAFT（状态由冻结/解冻专用端点变更，账务红线第 5 条）；
     * 同一 {@code requestId} 重放返回首次创建结果（概要设计 §10.1，数据库部分唯一索引兜底并发）；
     * {@code code} 全局唯一（先查后插，数据库唯一索引兜底并发）。
     */
    @Transactional
    public MappingDefResponse create(MappingDefCreateRequest request) {
        validatePeriod(request.effectiveFrom(), request.effectiveTo());
        var existing = mappingDefMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            // 幂等重放：同一 requestId 返回首次创建结果
            return toResponse(existing.get());
        }
        if (mappingDefMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("RULE_MAPPING_CODE_DUPLICATED",
                    "映射编码已存在：" + request.code());
        }

        try {
            var def = new MappingDef(null, request.code(), request.name(), DEFAULT_STATUS,
                    request.effectiveFrom(), request.effectiveTo(), request.requestId(), null, null, null);
            mappingDefMapper.insert(def);
            return toResponse(mappingDefMapper.selectByCode(request.code()).orElseThrow());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突，不再访问数据库
            throw BizException.conflict("RULE_MAPPING_CODE_DUPLICATED",
                    "映射编码已存在：" + request.code());
        }
    }

    /**
     * 更新映射定义：仅 DRAFT 可编辑（FROZEN 内容不可变，账务红线第 5 条）；
     * 乐观锁 {@code rowVersion} 条件更新（冲突 409）；改编码时校验新编码未被占用。
     */
    @Transactional
    public MappingDefResponse update(Long id, MappingDefUpdateRequest request) {
        var existing = requireDefExists(id);
        requireDraftForUpdate(existing.status(), "RULE_MAPPING_FROZEN", "映射定义");
        validatePeriod(request.effectiveFrom(), request.effectiveTo());

        // 改编码且与其他记录冲突：先查后改（唯一违例会中止事务，须提前判定）
        if (!existing.code().equals(request.code())) {
            var byCode = mappingDefMapper.selectByCode(request.code());
            if (byCode.isPresent() && !byCode.get().id().equals(id)) {
                throw BizException.conflict("RULE_MAPPING_CODE_DUPLICATED",
                        "映射编码已存在：" + request.code());
            }
        }

        var updated = new MappingDef(id, request.code(), request.name(), existing.status(),
                request.effectiveFrom(), request.effectiveTo(), existing.requestId(), request.rowVersion(),
                null, null);
        int rows = mappingDefMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("RULE_MAPPING_VERSION_CONFLICT",
                    "映射定义已被其他操作更新，请刷新后重试");
        }
        return toResponse(requireDefExists(id));
    }

    /**
     * 删除映射定义：先删映射行再删头。
     */
    @Transactional
    public void delete(Long id) {
        requireDefExists(id);
        mappingItemMapper.deleteByMappingId(id);
        mappingDefMapper.deleteById(id);
    }

    // ===== 映射行子资源 =====

    @Transactional(readOnly = true)
    public List<MappingItemResponse> listItems(Long mappingId) {
        requireDefExists(mappingId);
        return mappingItemMapper.selectByMappingId(mappingId).stream()
                .map(MappingDefService::toItemResponse)
                .toList();
    }

    /**
     * 新增映射行：取值方式与对应字段联动校验（命中 422 明细）；{@code targetField} 同一映射内
     * 服务层先查重给出友好 422（数据库唯一索引兜底并发，冲突 409）。
     * 父映射定义非 DRAFT（FROZEN 内容不可变）时拒绝 409（账务红线第 5 条）。
     */
    @Transactional
    public MappingItemResponse addItem(Long mappingId, MappingItemCreateRequest request) {
        var def = requireDefExists(mappingId);
        requireDraftForUpdate(def.status(), "RULE_MAPPING_FROZEN", "映射定义");
        var fields = validateItem(null, request.targetField(), request.valueMethod(), request.sourceField(),
                request.constantValue(), request.valueSetId(), request.symbol(), request.concatOrder());
        ensureTargetFieldUnique(mappingId, null, request.targetField().trim());
        var item = new MappingItem(null, mappingId, request.targetField().trim(), request.valueMethod(),
                fields.sourceField(), fields.constantValue(), fields.valueSetId(), fields.symbol(),
                fields.concatOrder(), request.displayOrder() == null ? 0 : request.displayOrder(),
                null, null, null);
        try {
            return toItemResponse(mappingItemMapper.insert(item));
        } catch (DuplicateKeyException e) {
            // 唯一约束 (mapping_id, target_field) 冲突兜底（并发窗口）
            throw BizException.conflict("RULE_MAPPING_ITEM_TARGET_FIELD_DUPLICATED",
                    "同一映射内目标字段已存在：" + request.targetField());
        }
    }

    /**
     * 更新映射行：乐观锁 {@code rowVersion} 条件更新（冲突 409）；取值方式联动校验同创建，
     * 目标字段查重排除自身。父映射定义非 DRAFT（FROZEN 内容不可变）时拒绝 409（账务红线第 5 条）。
     */
    @Transactional
    public MappingItemResponse updateItem(Long mappingId, Long itemId, MappingItemUpdateRequest request) {
        var def = requireDefExists(mappingId);
        requireDraftForUpdate(def.status(), "RULE_MAPPING_FROZEN", "映射定义");
        var existing = requireItemExists(mappingId, itemId);
        var fields = validateItem(itemId, request.targetField(), request.valueMethod(), request.sourceField(),
                request.constantValue(), request.valueSetId(), request.symbol(), request.concatOrder());
        ensureTargetFieldUnique(mappingId, itemId, request.targetField().trim());
        var updated = new MappingItem(itemId, mappingId, request.targetField().trim(), request.valueMethod(),
                fields.sourceField(), fields.constantValue(), fields.valueSetId(), fields.symbol(),
                fields.concatOrder(), request.displayOrder() == null ? existing.displayOrder() : request.displayOrder(),
                request.rowVersion(), null, null);
        try {
            int rows = mappingItemMapper.update(updated);
            if (rows == 0) {
                throw BizException.conflict("RULE_MAPPING_ITEM_VERSION_CONFLICT",
                        "映射行已被其他操作更新，请刷新后重试");
            }
        } catch (DuplicateKeyException e) {
            // 唯一约束 (mapping_id, target_field) 冲突兜底（并发窗口）
            throw BizException.conflict("RULE_MAPPING_ITEM_TARGET_FIELD_DUPLICATED",
                    "同一映射内目标字段已存在：" + request.targetField());
        }
        return toItemResponse(requireItemExists(mappingId, itemId));
    }

    @Transactional
    public void deleteItem(Long mappingId, Long itemId) {
        var def = requireDefExists(mappingId);
        requireDraftForUpdate(def.status(), "RULE_MAPPING_FROZEN", "映射定义");
        requireItemExists(mappingId, itemId);
        mappingItemMapper.deleteById(itemId);
    }

    /**
     * 校验映射定义完整性（P2-13，为 P2-16 冻结前校验预留）：只校验不落库。
     *
     * <p>覆盖有效期（{@code effectiveFrom < effectiveTo}，空失效日=长期有效）、
     * 每个映射行的取值方式联动缺失、同一映射内目标字段重复；
     * {@code valid=false} 时返回全部命中明细（映射头级错误的 {@code itemId/targetField} 为 {@code null}）。
     */
    @Transactional(readOnly = true)
    public MappingValidationResponse validate(Long id) {
        MappingDef def = requireDefExists(id);
        List<MappingItem> items = mappingItemMapper.selectByMappingId(id);
        List<MappingValidationError> errors = new ArrayList<>();

        if (def.effectiveFrom() != null && def.effectiveTo() != null
                && !def.effectiveFrom().isBefore(def.effectiveTo())) {
            errors.add(new MappingValidationError(null, null, "INVALID_PERIOD",
                    "有效期须满足 effectiveFrom < effectiveTo"));
        }

        for (MappingItem item : items) {
            boolean valueSetExists = item.valueSetId() != null
                    && valueSetReadService.findById(item.valueSetId()).isPresent();
            errors.addAll(collectItemErrors(item.id(), item.targetField(), item.valueMethod(),
                    item.sourceField(), item.constantValue(), item.valueSetId(), valueSetExists,
                    item.concatOrder()));
        }
        errors.addAll(collectDuplicateTargetErrors(items));
        return MappingValidationResponse.of(errors);
    }

    // ===== 私有辅助 =====

    /**
     * 取值方式与对应字段联动校验（P2-13：命中错误汇总为 422 统一错误体 details.errors）。
     *
     * <p>返回归一化后的非关联字段集合：非当前取值方式使用的字段统一落 NULL；
     * {@code symbol} 为预留列，任意方式均可携带（去除首尾空白，空则存 NULL）。
     */
    private NormalizedItem validateItem(Long itemId, String targetField, String valueMethod, String sourceField,
                                        String constantValue, Long valueSetId, String symbol,
                                        Integer concatOrder) {
        String source = trimToNull(sourceField);
        String constant = trimToNull(constantValue);
        String sym = trimToNull(symbol);
        ValueSet valueSet = valueSetId == null ? null : valueSetReadService.findById(valueSetId).orElse(null);
        List<MappingValidationError> errors = collectItemErrors(itemId, targetField, valueMethod,
                source, constant, valueSetId, valueSet != null, concatOrder);
        // VALUESET 引用须存在且未过期（账务红线第 7 条 [from,to)）：effective_to 为空或 > 今天，
        // 停用（effective_to=今天）及更早失效的值集一律拒绝引用
        if ("VALUESET".equals(valueMethod) && valueSet != null && valueSet.effectiveTo() != null
                && !valueSet.effectiveTo().isAfter(LocalDate.now())) {
            errors.add(new MappingValidationError(itemId, targetField == null ? "" : targetField.trim(),
                    "VALUE_SET_EXPIRED",
                    "值集已过期：id=" + valueSetId + "（effectiveTo=" + valueSet.effectiveTo() + "）"));
        }
        if (!errors.isEmpty()) {
            throw BizException.unprocessable("RULE_MAPPING_ITEM_INVALID", "映射行校验失败",
                    Map.of("errors", errors));
        }
        return switch (valueMethod) {
            case "SOURCE" -> new NormalizedItem(source, null, null, sym, null);
            case "CONSTANT" -> new NormalizedItem(null, constant, null, sym, null);
            case "VALUESET" -> new NormalizedItem(null, null, valueSetId, sym, null);
            case "CONCAT" -> new NormalizedItem(source, null, null, sym, concatOrder);
            // valueMethod 非法时 collectItemErrors 已收集 VALUE_METHOD_INVALID 并抛出，不会走到这里
            default -> throw new IllegalStateException("未预期的取值方式：" + valueMethod);
        };
    }

    /**
     * 收集单条映射行的校验错误（保存路径与 /validate 共用，纯函数）。
     *
     * <p>{@code sourceField/constantValue} 已由调用方 trimToNull；{@code valueSetExists}
     * 仅对 VALUESET 有意义（{@code valueSetId != null} 且值集存在）。
     */
    private static List<MappingValidationError> collectItemErrors(Long itemId, String targetField,
                                                                  String valueMethod, String sourceField,
                                                                  String constantValue, Long valueSetId,
                                                                  boolean valueSetExists, Integer concatOrder) {
        List<MappingValidationError> errors = new ArrayList<>();
        String target = targetField == null ? "" : targetField.trim();
        if (targetField == null || targetField.isBlank()) {
            errors.add(new MappingValidationError(itemId, target, "TARGET_FIELD_REQUIRED",
                    "目标字段名不能为空"));
        }
        if (!VALUE_METHODS.contains(valueMethod)) {
            errors.add(new MappingValidationError(itemId, target, "VALUE_METHOD_INVALID",
                    "valueMethod 须为 SOURCE/CONSTANT/VALUESET/CONCAT 之一：" + valueMethod));
            return errors;
        }
        switch (valueMethod) {
            case "SOURCE" -> {
                if (sourceField == null) {
                    errors.add(new MappingValidationError(itemId, target, "SOURCE_FIELD_REQUIRED",
                            "取值方式 SOURCE 需要来源字段 sourceField"));
                }
            }
            case "CONSTANT" -> {
                if (constantValue == null) {
                    errors.add(new MappingValidationError(itemId, target, "CONSTANT_VALUE_REQUIRED",
                            "取值方式 CONSTANT 需要常数值 constantValue"));
                }
            }
            case "VALUESET" -> {
                if (valueSetId == null) {
                    errors.add(new MappingValidationError(itemId, target, "VALUE_SET_REQUIRED",
                            "取值方式 VALUESET 需要值集 valueSetId"));
                } else if (!valueSetExists) {
                    errors.add(new MappingValidationError(itemId, target, "VALUE_SET_NOT_FOUND",
                            "值集不存在：id=" + valueSetId));
                }
            }
            case "CONCAT" -> {
                if (sourceField == null) {
                    errors.add(new MappingValidationError(itemId, target, "SOURCE_FIELD_REQUIRED",
                            "取值方式 CONCAT 需要来源字段 sourceField"));
                }
                if (concatOrder == null) {
                    errors.add(new MappingValidationError(itemId, target, "CONCAT_ORDER_REQUIRED",
                            "取值方式 CONCAT 需要拼接顺序 concatOrder"));
                }
            }
            default -> {
                // 不会走到（非法 valueMethod 已在上面拦截并 return）
            }
        }
        return errors;
    }

    /**
     * 同一映射内目标字段查重（服务层友好 422；数据库唯一索引兜底并发转 409）。
     */
    private void ensureTargetFieldUnique(Long mappingId, Long excludeItemId, String targetField) {
        String target = targetField == null ? "" : targetField.trim();
        boolean duplicated = mappingItemMapper.selectByMappingId(mappingId).stream()
                .anyMatch(item -> !item.id().equals(excludeItemId) && target.equals(item.targetField()));
        if (duplicated) {
            throw BizException.unprocessable("RULE_MAPPING_ITEM_TARGET_FIELD_DUPLICATED",
                    "同一映射内目标字段已存在：" + target,
                    Map.of("errors", List.of(new MappingValidationError(excludeItemId, target,
                            "TARGET_FIELD_DUPLICATED", "同一映射内目标字段已存在：" + target))));
        }
    }

    /**
     * 收集同一映射内重复目标列错误（/validate 用；每个重复目标字段报告一次）。
     */
    private static List<MappingValidationError> collectDuplicateTargetErrors(List<MappingItem> items) {
        List<MappingValidationError> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Set<String> reported = new HashSet<>();
        for (MappingItem item : items) {
            String target = item.targetField() == null ? null : item.targetField().trim();
            if (target == null || target.isEmpty()) {
                continue;
            }
            if (!seen.add(target) && reported.add(target)) {
                errors.add(new MappingValidationError(null, target, "TARGET_FIELD_DUPLICATED",
                        "目标字段重复：" + target));
            }
        }
        return errors;
    }

    private MappingDef requireDefExists(Long id) {
        return mappingDefMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("RULE_MAPPING_NOT_FOUND",
                        "映射定义不存在：id=" + id));
    }

    private MappingItem requireItemExists(Long mappingId, Long itemId) {
        var item = mappingItemMapper.selectById(itemId);
        if (item.isEmpty() || !item.get().mappingId().equals(mappingId)) {
            throw BizException.notFound("RULE_MAPPING_ITEM_NOT_FOUND",
                    "映射行不存在：mappingId=" + mappingId + ", itemId=" + itemId);
        }
        return item.get();
    }

    private static void validatePeriod(LocalDate effectiveFrom, LocalDate effectiveTo) {
        if (effectiveFrom == null) {
            throw BizException.badRequest("RULE_MAPPING_INVALID_PERIOD", "effectiveFrom 不能为空");
        }
        if (effectiveTo != null && !effectiveFrom.isBefore(effectiveTo)) {
            throw BizException.badRequest("RULE_MAPPING_INVALID_PERIOD",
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

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static MappingDefResponse toResponse(MappingDef def) {
        return new MappingDefResponse(def.id(), def.code(), def.name(), def.status(),
                def.effectiveFrom(), def.effectiveTo(), def.rowVersion(), def.createdAt(), def.updatedAt());
    }

    private static MappingItemResponse toItemResponse(MappingItem item) {
        return new MappingItemResponse(item.id(), item.mappingId(), item.targetField(), item.valueMethod(),
                item.sourceField(), item.constantValue(), item.valueSetId(), item.symbol(), item.concatOrder(),
                item.displayOrder(), item.rowVersion(), item.createdAt(), item.updatedAt());
    }

    /**
     * 归一化后的映射行字段（仅保留当前取值方式使用的字段 + symbol）。
     */
    private record NormalizedItem(String sourceField, String constantValue, Long valueSetId,
                                  String symbol, Integer concatOrder) {
    }
}
