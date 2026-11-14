package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.rule.api.MappingDefCreateRequest;
import com.fmp.accounting.rule.api.MappingDefResponse;
import com.fmp.accounting.rule.api.MappingDefUpdateRequest;
import com.fmp.accounting.rule.api.MappingItemCreateRequest;
import com.fmp.accounting.rule.api.MappingItemResponse;
import com.fmp.accounting.rule.api.MappingItemUpdateRequest;
import com.fmp.accounting.rule.domain.MappingDef;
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
import java.util.List;
import java.util.Set;

/**
 * 映射定义用例（P2-12）：映射头 CRUD + 映射行 CRUD。
 *
 * <p>映射定义是数据规则/会计规则的目标字段取值构件（概要设计 §5.1：值集 → 映射 → 数据规则）；
 * 映射行逐目标字段描述取值方式（概要设计 §4.3 映射表格行编辑）。
 *
 * <p>取值方式与对应字段联动校验（本期只存不解释）：
 * <ul>
 *   <li>SOURCE：{@code sourceField} 必填；</li>
 *   <li>CONSTANT：{@code constantValue} 必填；</li>
 *   <li>VALUESET：{@code valueSetId} 必填且 {@code value_set(id)} 存在；</li>
 *   <li>CONCAT：{@code sourceField}、{@code concatOrder} 必填。</li>
 * </ul>
 * 非当前取值方式使用的字段统一落 NULL，保持数据库内容干净。
 *
 * <p>{@code status} 复用 rule 模块 ConfigStatus 字符串值（DRAFT/FROZEN/DISABLED）；
 * 头行更新均携带 {@code rowVersion} 乐观锁，冲突 409（概要设计 §10.1 / 账务红线第 5 条）。
 */
@Service
public class MappingDefService {

    /** 配置状态三值（与 rule 模块 ConfigStatus 一致） */
    private static final Set<String> STATUSES = Set.of("DRAFT", "FROZEN", "DISABLED");

    /** 取值方式四值（概要设计 §4.3 映射表格行编辑） */
    private static final Set<String> VALUE_METHODS = Set.of("SOURCE", "CONSTANT", "VALUESET", "CONCAT");

    private static final String DEFAULT_STATUS = "DRAFT";

    private final MappingDefMapper mappingDefMapper;
    private final MappingItemMapper mappingItemMapper;
    private final ValueSetMapper valueSetMapper;

    public MappingDefService(MappingDefMapper mappingDefMapper,
                             MappingItemMapper mappingItemMapper,
                             ValueSetMapper valueSetMapper) {
        this.mappingDefMapper = mappingDefMapper;
        this.mappingItemMapper = mappingItemMapper;
        this.valueSetMapper = valueSetMapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<MappingDefResponse> page(String codeLike, String nameLike, PageRequest pageRequest) {
        long total = mappingDefMapper.count(codeLike, nameLike);
        var list = mappingDefMapper
                .selectPage(codeLike, nameLike, pageRequest.getPageSize(), pageRequest.offset())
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
     * 创建映射定义：{@code status} 缺省 DRAFT；{@code code} 全局唯一
     * （先查后插，数据库唯一索引兜底并发）。
     */
    @Transactional
    public MappingDefResponse create(MappingDefCreateRequest request) {
        validatePeriod(request.effectiveFrom(), request.effectiveTo());
        String status = request.status() == null ? DEFAULT_STATUS : request.status();
        if (!STATUSES.contains(status)) {
            throw BizException.badRequest("RULE_MAPPING_INVALID_STATUS",
                    "status 须为 DRAFT/FROZEN/DISABLED 之一：" + status);
        }
        if (mappingDefMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("RULE_MAPPING_CODE_DUPLICATED",
                    "映射编码已存在：" + request.code());
        }

        try {
            var def = new MappingDef(null, request.code(), request.name(), status,
                    request.effectiveFrom(), request.effectiveTo(), null, null, null);
            mappingDefMapper.insert(def);
            return toResponse(mappingDefMapper.selectByCode(request.code()).orElseThrow());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突，不再访问数据库
            throw BizException.conflict("RULE_MAPPING_CODE_DUPLICATED",
                    "映射编码已存在：" + request.code());
        }
    }

    /**
     * 更新映射定义：乐观锁 {@code rowVersion} 条件更新（冲突 409）；改编码时校验新编码未被占用。
     */
    @Transactional
    public MappingDefResponse update(Long id, MappingDefUpdateRequest request) {
        var existing = requireDefExists(id);
        validatePeriod(request.effectiveFrom(), request.effectiveTo());
        if (!STATUSES.contains(request.status())) {
            throw BizException.badRequest("RULE_MAPPING_INVALID_STATUS",
                    "status 须为 DRAFT/FROZEN/DISABLED 之一：" + request.status());
        }

        // 改编码且与其他记录冲突：先查后改（唯一违例会中止事务，须提前判定）
        if (!existing.code().equals(request.code())) {
            var byCode = mappingDefMapper.selectByCode(request.code());
            if (byCode.isPresent() && !byCode.get().id().equals(id)) {
                throw BizException.conflict("RULE_MAPPING_CODE_DUPLICATED",
                        "映射编码已存在：" + request.code());
            }
        }

        var updated = new MappingDef(id, request.code(), request.name(), request.status(),
                request.effectiveFrom(), request.effectiveTo(), request.rowVersion(), null, null);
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
     * 新增映射行：取值方式与对应字段联动校验；{@code targetField} 同一映射内唯一
     * （数据库唯一索引兜底，冲突 409）。
     */
    @Transactional
    public MappingItemResponse addItem(Long mappingId, MappingItemCreateRequest request) {
        requireDefExists(mappingId);
        var fields = validateItem(request.targetField(), request.valueMethod(), request.sourceField(),
                request.constantValue(), request.valueSetId(), request.symbol(), request.concatOrder());
        var item = new MappingItem(null, mappingId, request.targetField().trim(), request.valueMethod(),
                fields.sourceField(), fields.constantValue(), fields.valueSetId(), fields.symbol(),
                fields.concatOrder(), request.displayOrder() == null ? 0 : request.displayOrder(),
                null, null, null);
        try {
            return toItemResponse(mappingItemMapper.insert(item));
        } catch (DuplicateKeyException e) {
            // 唯一约束 (mapping_id, target_field) 冲突兜底
            throw BizException.conflict("RULE_MAPPING_ITEM_TARGET_FIELD_DUPLICATED",
                    "同一映射内目标字段已存在：" + request.targetField());
        }
    }

    /**
     * 更新映射行：乐观锁 {@code rowVersion} 条件更新（冲突 409）；取值方式联动校验同创建。
     */
    @Transactional
    public MappingItemResponse updateItem(Long mappingId, Long itemId, MappingItemUpdateRequest request) {
        requireDefExists(mappingId);
        var existing = requireItemExists(mappingId, itemId);
        var fields = validateItem(request.targetField(), request.valueMethod(), request.sourceField(),
                request.constantValue(), request.valueSetId(), request.symbol(), request.concatOrder());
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
            // 唯一约束 (mapping_id, target_field) 冲突兜底
            throw BizException.conflict("RULE_MAPPING_ITEM_TARGET_FIELD_DUPLICATED",
                    "同一映射内目标字段已存在：" + request.targetField());
        }
        return toItemResponse(requireItemExists(mappingId, itemId));
    }

    @Transactional
    public void deleteItem(Long mappingId, Long itemId) {
        requireDefExists(mappingId);
        requireItemExists(mappingId, itemId);
        mappingItemMapper.deleteById(itemId);
    }

    // ===== 私有辅助 =====

    /**
     * 取值方式与对应字段联动校验（本期只存不解释）。
     *
     * <p>返回归一化后的非关联字段集合：非当前取值方式使用的字段统一落 NULL；
     * {@code symbol} 为预留列，任意方式均可携带（去除首尾空白，空则存 NULL）。
     */
    private NormalizedItem validateItem(String targetField, String valueMethod, String sourceField,
                                        String constantValue, Long valueSetId, String symbol,
                                        Integer concatOrder) {
        if (targetField == null || targetField.isBlank()) {
            throw BizException.badRequest("RULE_MAPPING_ITEM_TARGET_FIELD_REQUIRED",
                    "目标字段名不能为空");
        }
        if (!VALUE_METHODS.contains(valueMethod)) {
            throw BizException.badRequest("RULE_MAPPING_ITEM_INVALID_METHOD",
                    "valueMethod 须为 SOURCE/CONSTANT/VALUESET/CONCAT 之一：" + valueMethod);
        }
        String source = trimToNull(sourceField);
        String constant = trimToNull(constantValue);
        String sym = trimToNull(symbol);
        return switch (valueMethod) {
            case "SOURCE" -> {
                if (source == null) {
                    throw BizException.badRequest("RULE_MAPPING_ITEM_SOURCE_FIELD_REQUIRED",
                            "取值方式 SOURCE 需要来源字段 sourceField");
                }
                yield new NormalizedItem(source, null, null, sym, null);
            }
            case "CONSTANT" -> {
                if (constant == null) {
                    throw BizException.badRequest("RULE_MAPPING_ITEM_CONSTANT_VALUE_REQUIRED",
                            "取值方式 CONSTANT 需要常数值 constantValue");
                }
                yield new NormalizedItem(null, constant, null, sym, null);
            }
            case "VALUESET" -> {
                if (valueSetId == null) {
                    throw BizException.badRequest("RULE_MAPPING_ITEM_VALUE_SET_REQUIRED",
                            "取值方式 VALUESET 需要值集 valueSetId");
                }
                if (valueSetMapper.selectById(valueSetId).isEmpty()) {
                    throw BizException.badRequest("RULE_MAPPING_VALUE_SET_NOT_FOUND",
                            "值集不存在：id=" + valueSetId);
                }
                yield new NormalizedItem(null, null, valueSetId, sym, null);
            }
            case "CONCAT" -> {
                if (source == null) {
                    throw BizException.badRequest("RULE_MAPPING_ITEM_SOURCE_FIELD_REQUIRED",
                            "取值方式 CONCAT 需要来源字段 sourceField");
                }
                if (concatOrder == null) {
                    throw BizException.badRequest("RULE_MAPPING_ITEM_CONCAT_ORDER_REQUIRED",
                            "取值方式 CONCAT 需要拼接顺序 concatOrder");
                }
                yield new NormalizedItem(source, null, null, sym, concatOrder);
            }
            default -> throw BizException.badRequest("RULE_MAPPING_ITEM_INVALID_METHOD",
                    "valueMethod 须为 SOURCE/CONSTANT/VALUESET/CONCAT 之一：" + valueMethod);
        };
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
        if (effectiveFrom != null && effectiveTo != null && !effectiveFrom.isBefore(effectiveTo)) {
            throw BizException.badRequest("RULE_MAPPING_INVALID_PERIOD",
                    "有效期须满足 effectiveFrom < effectiveTo");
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
