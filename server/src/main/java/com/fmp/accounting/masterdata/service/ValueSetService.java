package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.ValueSetCreateRequest;
import com.fmp.accounting.masterdata.api.ValueSetItemCreateRequest;
import com.fmp.accounting.masterdata.api.ValueSetItemResponse;
import com.fmp.accounting.masterdata.api.ValueSetItemUpdateRequest;
import com.fmp.accounting.masterdata.api.ValueSetReferenceResponse;
import com.fmp.accounting.masterdata.api.ValueSetResponse;
import com.fmp.accounting.masterdata.api.ValueSetStatusRequest;
import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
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
 * 值集用例（P1-04-a 契约示例 + P2-03 值项维护 + P2-08 引用查询与停用/删除约束）：
 * 分页查询、幂等创建、值项维护、引用查询、停用/启用、删除。
 */
@Service
public class ValueSetService {

    /** 值集三种定义类型（PRD §4.4：自由/类似/结构） */
    private static final Set<String> DEFINITION_TYPES = Set.of("FREE", "SIMILAR", "STRUCTURED");

    /** 缺省定义类型：历史数据与未显式指定的创建命令统一为 FREE */
    private static final String DEFAULT_DEFINITION_TYPE = "FREE";

    private final ValueSetMapper valueSetMapper;
    private final ValueSetItemMapper valueSetItemMapper;
    private final ReferenceQueryService referenceQueryService;

    public ValueSetService(ValueSetMapper valueSetMapper,
                           ValueSetItemMapper valueSetItemMapper,
                           ReferenceQueryService referenceQueryService) {
        this.valueSetMapper = valueSetMapper;
        this.valueSetItemMapper = valueSetItemMapper;
        this.referenceQueryService = referenceQueryService;
    }

    @Transactional(readOnly = true)
    public PageResponse<ValueSetResponse> page(String codeLike, String sortField, String sortOrder,
                                               PageRequest pageRequest) {
        long total = valueSetMapper.count(codeLike);
        var list = valueSetMapper
                .selectPage(codeLike, sortField, sortOrder, pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(ValueSetService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    /**
     * 幂等创建（概要设计 §10.1）：
     *
     * <ol>
     *   <li>同一 {@code requestId} 重放：返回首次创建结果（HTTP 语义由调用方按 200 处理，
     *       此处直接返回已有记录，由数据库部分唯一索引兜底并发）；</li>
     *   <li>{@code requestId} 不同但 {@code code} 已存在：409 冲突。</li>
     * </ol>
     *
     * <p>{@code definitionType} 缺省为 FREE，显式提供时限定三值（controller 层 Bean Validation
     * 与数据库 CHECK 约束共同兜底；此处再校验以覆盖 service 直连调用）。
     */
    @Transactional
    public ValueSetResponse create(ValueSetCreateRequest request) {
        if (request.effectiveFrom() != null && request.effectiveTo() != null
                && !request.effectiveFrom().isBefore(request.effectiveTo())) {
            throw BizException.badRequest("MD_VALUE_SET_INVALID_PERIOD",
                    "有效期须满足 effectiveFrom < effectiveTo");
        }
        String definitionType = request.definitionType() == null
                ? DEFAULT_DEFINITION_TYPE
                : request.definitionType();
        if (!DEFINITION_TYPES.contains(definitionType)) {
            throw BizException.badRequest("MD_VALUE_SET_INVALID_DEFINITION_TYPE",
                    "definitionType 须为 FREE/SIMILAR/STRUCTURED 之一：" + definitionType);
        }

        var existing = valueSetMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            // 幂等重放：同一 requestId 返回首次创建结果
            return toResponse(existing.get());
        }
        // requestId 不同而 code 已存在：409（PostgreSQL 唯一违例会中止当前事务，须先查后插，不做脏事务内捕获）
        if (valueSetMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("MD_VALUE_SET_CODE_DUPLICATED",
                    "值集编码已存在：" + request.code());
        }

        try {
            var valueSet = new ValueSet(null, request.code(), request.name(), request.description(),
                    definitionType, request.effectiveFrom(), request.effectiveTo(), request.requestId(),
                    null, null, null);
            valueSetMapper.insert(valueSet);
            return toResponse(valueSetMapper.selectByCode(request.code()).orElseThrow());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突，不再访问数据库
            throw BizException.conflict("MD_VALUE_SET_CODE_DUPLICATED",
                    "值集编码已存在：" + request.code());
        }
    }

    // ===== P2-03 值项维护 =====

    /**
     * 查询值集的值项列表（按 display_order 升序、item_code 升序）。
     */
    @Transactional(readOnly = true)
    public List<ValueSetItemResponse> listItems(Long valueSetId) {
        requireValueSetExists(valueSetId);
        return valueSetItemMapper.selectByValueSetId(valueSetId).stream()
                .map(ValueSetService::toItemResponse)
                .toList();
    }

    /**
     * 新增值项：同值集内 item_code 唯一（数据库唯一索引兜底并发）。
     */
    @Transactional
    public ValueSetItemResponse addItem(Long valueSetId, ValueSetItemCreateRequest request) {
        requireValueSetExists(valueSetId);
        validateItemPeriod(request.effectiveFrom(), request.effectiveTo());

        // 先查后插，避免唯一违例中止事务后无法继续返回语义化错误
        if (valueSetItemMapper.selectByValueSetIdAndItemCode(valueSetId, request.itemCode()).isPresent()) {
            throw BizException.conflict("MD_VALUE_SET_ITEM_CODE_DUPLICATED",
                    "值项编码已存在：" + request.itemCode());
        }

        try {
            var item = new ValueSetItem(null, valueSetId, request.itemCode(), request.itemLabel(),
                    request.displayOrder() == null ? 0 : request.displayOrder(),
                    request.enabled() == null || request.enabled(),
                    request.effectiveFrom(), request.effectiveTo(), null, null, null);
            valueSetItemMapper.insert(item);
            return toItemResponse(valueSetItemMapper
                    .selectByValueSetIdAndItemCode(valueSetId, request.itemCode()).orElseThrow());
        } catch (DuplicateKeyException e) {
            throw BizException.conflict("MD_VALUE_SET_ITEM_CODE_DUPLICATED",
                    "值项编码已存在：" + request.itemCode());
        }
    }

    /**
     * 更新值项：乐观锁 {@code version} 条件更新（概要设计 §10.1，冲突 409）。
     */
    @Transactional
    public ValueSetItemResponse updateItem(Long valueSetId, Long itemId, ValueSetItemUpdateRequest request) {
        requireValueSetExists(valueSetId);
        var existing = requireItemExists(valueSetId, itemId);
        validateItemPeriod(request.effectiveFrom(), request.effectiveTo());

        var updated = new ValueSetItem(itemId, valueSetId, request.itemCode(), request.itemLabel(),
                request.displayOrder() == null ? existing.displayOrder() : request.displayOrder(),
                request.enabled() == null ? existing.enabled() : request.enabled(),
                request.effectiveFrom(), request.effectiveTo(), request.version(), null, null);
        int rows = valueSetItemMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("MD_VALUE_SET_ITEM_VERSION_CONFLICT",
                    "值项已被其他操作更新，请刷新后重试");
        }
        return toItemResponse(requireItemExists(valueSetId, itemId));
    }

    /**
     * 删除值项：本期无引用校验，直接物理删除。
     *
     * <p>说明：值项属配置数据，按概要设计 §7.3「被引用对象不可物理删除」，
     * 引用约束在 P2-08（值集与值项引用校验）补齐；届时此处需先校验无引用再删除。
     */
    @Transactional
    public void deleteItem(Long valueSetId, Long itemId) {
        requireValueSetExists(valueSetId);
        requireItemExists(valueSetId, itemId);
        valueSetItemMapper.deleteById(itemId);
    }

    // ===== P2-08 引用查询与停用/删除约束 =====

    /**
     * 查询引用该值集的配置对象清单。
     *
     * <p>已接入真实引用：映射行（mapping_item）以 VALUESET 方式引用值集时在此返回
     * 引用方（对象类型 MAPPING_DEF、映射编码）；无引用返回空列表。
     */
    @Transactional(readOnly = true)
    public List<ValueSetReferenceResponse> listReferences(Long valueSetId) {
        requireValueSetExists(valueSetId);
        return referenceQueryService.listReferences(valueSetId);
    }

    /**
     * 删除值集（P2-08，概要设计 §5.3「被引用的值集不可物理删除」）。
     *
     * <p>无引用才允许删除；值集整体删除同时级联删除其全部值项。
     * 引用存在返回 409；值集不存在返回 404。
     */
    @Transactional
    public void delete(Long valueSetId) {
        requireValueSetExists(valueSetId);
        if (!referenceQueryService.listReferences(valueSetId).isEmpty()) {
            throw BizException.conflict("MD_VALUE_SET_REFERENCED",
                    "值集已被引用，不可删除：id=" + valueSetId);
        }
        valueSetItemMapper.deleteByValueSetId(valueSetId);
        valueSetMapper.deleteById(valueSetId);
    }

    /**
     * 停用值集（P2-08，PRD §4.4「截止日期，即值集在当日及之后不可用」）。
     *
     * <p>状态迁移 CAS：前置「启用中」（{@code effective_to IS NULL}），成功后
     * {@code effective_to = 当日} 且 {@code version + 1}；重复停用或版本不匹配均返回 409。
     *
     * <p>说明：{@code value_set} 表无独立 status 列（本票无新 Flyway 迁移），
     * 停用语义按 PRD §4.4 以「截止日期」表达；P3 引入真实引用后，停用值集不得再被
     * 新配置引用，历史引用仍可读（此处留注释）。
     */
    @Transactional
    public ValueSetResponse disable(Long valueSetId, ValueSetStatusRequest request) {
        requireValueSetExists(valueSetId);
        int rows = valueSetMapper.disable(valueSetId, request.version(), LocalDate.now());
        if (rows == 0) {
            throw statusConflict(valueSetId, request.version(), true);
        }
        return toResponse(requireValueSetExists(valueSetId));
    }

    /**
     * 启用值集（P2-08，与停用对称）：清空 {@code effective_to} 恢复长期有效。
     *
     * <p>状态迁移 CAS：前置「已停用」（{@code effective_to IS NOT NULL}），
     * 未停用或版本不匹配均返回 409。
     */
    @Transactional
    public ValueSetResponse enable(Long valueSetId, ValueSetStatusRequest request) {
        requireValueSetExists(valueSetId);
        int rows = valueSetMapper.enable(valueSetId, request.version());
        if (rows == 0) {
            throw statusConflict(valueSetId, request.version(), false);
        }
        return toResponse(requireValueSetExists(valueSetId));
    }

    /**
     * 状态迁移 CAS 失败判定：先区分版本冲突（409），否则为非法状态迁移（重复停用/未停用启用，409）。
     */
    private BizException statusConflict(Long valueSetId, Integer version, boolean disabling) {
        var current = requireValueSetExists(valueSetId);
        if (!current.version().equals(version)) {
            return BizException.conflict("MD_VALUE_SET_VERSION_CONFLICT",
                    "值集已被其他操作更新，请刷新后重试");
        }
        return disabling
                ? BizException.conflict("MD_VALUE_SET_ALREADY_DISABLED",
                        "值集已停用，不可重复停用：id=" + valueSetId)
                : BizException.conflict("MD_VALUE_SET_ALREADY_ENABLED",
                        "值集未停用，无需启用：id=" + valueSetId);
    }

    private ValueSet requireValueSetExists(Long valueSetId) {
        return valueSetMapper.selectById(valueSetId)
                .orElseThrow(() -> BizException.notFound("MD_VALUE_SET_NOT_FOUND",
                        "值集不存在：id=" + valueSetId));
    }

    private ValueSetItem requireItemExists(Long valueSetId, Long itemId) {
        var item = valueSetItemMapper.selectById(itemId);
        if (item.isEmpty() || !item.get().valueSetId().equals(valueSetId)) {
            throw BizException.notFound("MD_VALUE_SET_ITEM_NOT_FOUND",
                    "值项不存在：valueSetId=" + valueSetId + ", itemId=" + itemId);
        }
        return item.get();
    }

    private static void validateItemPeriod(java.time.LocalDate effectiveFrom, java.time.LocalDate effectiveTo) {
        if (effectiveFrom != null && effectiveTo != null && !effectiveFrom.isBefore(effectiveTo)) {
            throw BizException.badRequest("MD_VALUE_SET_ITEM_INVALID_PERIOD",
                    "有效期须满足 effectiveFrom < effectiveTo");
        }
    }

    private static ValueSetResponse toResponse(ValueSet valueSet) {
        return new ValueSetResponse(valueSet.id(), valueSet.code(), valueSet.name(),
                valueSet.description(), valueSet.definitionType(), valueSet.effectiveFrom(), valueSet.effectiveTo(),
                valueSet.version(), valueSet.createdAt(), valueSet.updatedAt());
    }

    private static ValueSetItemResponse toItemResponse(ValueSetItem item) {
        return new ValueSetItemResponse(item.id(), item.valueSetId(), item.itemCode(), item.itemLabel(),
                item.displayOrder(), item.enabled(), item.effectiveFrom(), item.effectiveTo(),
                item.version(), item.createdAt(), item.updatedAt());
    }
}
