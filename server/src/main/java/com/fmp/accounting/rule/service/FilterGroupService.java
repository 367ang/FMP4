package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.api.FilterConditionCreateRequest;
import com.fmp.accounting.rule.api.FilterConditionResponse;
import com.fmp.accounting.rule.api.FilterConditionUpdateRequest;
import com.fmp.accounting.rule.api.FilterFieldMetaResponse;
import com.fmp.accounting.rule.api.FilterGroupCreateRequest;
import com.fmp.accounting.rule.api.FilterGroupResponse;
import com.fmp.accounting.rule.api.FilterGroupUpdateRequest;
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterFieldMetaMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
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
 * 条件组用例（P2-05）：条件组头 CRUD + 条件叶子 CRUD + 字段元数据白名单。
 *
 * <p>条件组为结构化 AST（AND/OR 嵌套），本期只做建模与 CRUD，不做 AST 求值（求值归 P2-11）；
 * 字段名必须通过 {@code filter_field_meta} 白名单校验（概要设计 §4.3「字段名通过元数据选择，不手输列名」）。
 *
 * <p>{@code status} 复用 rule 模块 ConfigStatus 字符串值（DRAFT/FROZEN/DISABLED）；
 * 头行更新均携带 {@code rowVersion} 乐观锁，冲突 409（概要设计 §10.1 / 账务红线第 5 条）。
 */
@Service
public class FilterGroupService {

    /** 配置状态缺省值：创建一律 DRAFT，状态由冻结/解冻专用端点变更（账务红线第 5 条） */
    private static final String DEFAULT_STATUS = "DRAFT";

    /** 组内子项间逻辑 */
    private static final Set<String> LOGICS = Set.of("AND", "OR");

    /** 类型化操作符（概要设计 §4.3） */
    private static final Set<String> OPERATORS = Set.of(
            "EQ", "NE", "GT", "GE", "LT", "LE", "BETWEEN", "IN", "LIKE", "CONTAINS", "IS_NULL", "NOT_NULL");

    /** 空值操作符：条件值忽略，存空（账务红线第 7 条：空值只由 IS_NULL/NOT_NULL 处理） */
    private static final Set<String> NO_VALUE_OPERATORS = Set.of("IS_NULL", "NOT_NULL");

    private static final String DEFAULT_LOGIC = "AND";

    private final FilterGroupMapper filterGroupMapper;
    private final FilterConditionMapper filterConditionMapper;
    private final FilterFieldMetaMapper filterFieldMetaMapper;

    public FilterGroupService(FilterGroupMapper filterGroupMapper,
                              FilterConditionMapper filterConditionMapper,
                              FilterFieldMetaMapper filterFieldMetaMapper) {
        this.filterGroupMapper = filterGroupMapper;
        this.filterConditionMapper = filterConditionMapper;
        this.filterFieldMetaMapper = filterFieldMetaMapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<FilterGroupResponse> page(String codeLike, String nameLike,
                                                  String sortField, String sortOrder, PageRequest pageRequest) {
        long total = filterGroupMapper.count(codeLike, nameLike);
        var list = filterGroupMapper
                .selectPage(codeLike, nameLike, sortField, sortOrder,
                        pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(FilterGroupService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    @Transactional(readOnly = true)
    public FilterGroupResponse get(Long id) {
        return toResponse(requireGroupExists(id));
    }

    /**
     * 创建条件组：{@code logic} 缺省 AND、一律 DRAFT（状态由冻结/解冻专用端点变更，账务红线第 5 条）；
     * 同一 {@code requestId} 重放返回首次创建结果（概要设计 §10.1，数据库部分唯一索引兜底并发）；
     * {@code code} 全局唯一（先查后插，数据库唯一索引兜底并发）；父组必须存在（支持组嵌套）。
     */
    @Transactional
    public FilterGroupResponse create(FilterGroupCreateRequest request) {
        validatePeriod(request.effectiveFrom(), request.effectiveTo());
        String logic = request.logic() == null ? DEFAULT_LOGIC : request.logic();
        if (!LOGICS.contains(logic)) {
            throw BizException.badRequest("RULE_FILTER_GROUP_INVALID_LOGIC",
                    "logic 须为 AND/OR 之一：" + logic);
        }
        var existing = filterGroupMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            // 幂等重放：同一 requestId 返回首次创建结果
            return toResponse(existing.get());
        }
        if (filterGroupMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("RULE_FILTER_GROUP_CODE_DUPLICATED",
                    "条件组编码已存在：" + request.code());
        }
        validateParentGroup(request.parentGroupId(), null);

        try {
            var group = new FilterGroup(null, request.code(), request.name(), logic,
                    request.parentGroupId(), DEFAULT_STATUS, request.effectiveFrom(), request.effectiveTo(),
                    request.requestId(), null, null, null);
            filterGroupMapper.insert(group);
            return toResponse(filterGroupMapper.selectByCode(request.code()).orElseThrow());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突，不再访问数据库
            throw BizException.conflict("RULE_FILTER_GROUP_CODE_DUPLICATED",
                    "条件组编码已存在：" + request.code());
        }
    }

    /**
     * 更新条件组：仅 DRAFT 可编辑（FROZEN 内容不可变，账务红线第 5 条）；
     * 乐观锁 {@code rowVersion} 条件更新（冲突 409）；改编码时校验新编码未被占用；
     * 父组不能是自身且必须存在。
     */
    @Transactional
    public FilterGroupResponse update(Long id, FilterGroupUpdateRequest request) {
        var existing = requireGroupExists(id);
        requireDraftForUpdate(existing.status(), "RULE_FILTER_GROUP_FROZEN", "条件组");
        validatePeriod(request.effectiveFrom(), request.effectiveTo());
        if (!LOGICS.contains(request.logic())) {
            throw BizException.badRequest("RULE_FILTER_GROUP_INVALID_LOGIC",
                    "logic 须为 AND/OR 之一：" + request.logic());
        }

        // 改编码且与其他记录冲突：先查后改（唯一违例会中止事务，须提前判定）
        if (!existing.code().equals(request.code())) {
            var byCode = filterGroupMapper.selectByCode(request.code());
            if (byCode.isPresent() && !byCode.get().id().equals(id)) {
                throw BizException.conflict("RULE_FILTER_GROUP_CODE_DUPLICATED",
                        "条件组编码已存在：" + request.code());
            }
        }
        validateParentGroup(request.parentGroupId(), id);

        var updated = new FilterGroup(id, request.code(), request.name(), request.logic(),
                request.parentGroupId(), existing.status(), request.effectiveFrom(), request.effectiveTo(),
                existing.requestId(), request.rowVersion(), null, null);
        int rows = filterGroupMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("RULE_FILTER_GROUP_VERSION_CONFLICT",
                    "条件组已被其他操作更新，请刷新后重试");
        }
        return toResponse(requireGroupExists(id));
    }

    /**
     * 删除条件组：先删叶子条件再删头；存在子组时拒绝（保留嵌套 AST 完整性）。
     */
    @Transactional
    public void delete(Long id) {
        requireGroupExists(id);
        if (filterGroupMapper.countChildren(id) > 0) {
            throw BizException.conflict("RULE_FILTER_GROUP_HAS_CHILDREN",
                    "条件组存在子组，不可删除：id=" + id);
        }
        filterConditionMapper.deleteByGroupId(id);
        filterGroupMapper.deleteById(id);
    }

    // ===== 条件叶子子资源 =====

    @Transactional(readOnly = true)
    public List<FilterConditionResponse> listConditions(Long groupId) {
        requireGroupExists(groupId);
        return filterConditionMapper.selectByGroupId(groupId).stream()
                .map(FilterGroupService::toConditionResponse)
                .toList();
    }

    /**
     * 新增条件叶子：字段名须在元数据白名单内、操作符合法、按操作符校验 value 格式。
     * 父条件组非 DRAFT（FROZEN 内容不可变）时拒绝 409（账务红线第 5 条）。
     */
    @Transactional
    public FilterConditionResponse addCondition(Long groupId, FilterConditionCreateRequest request) {
        var group = requireGroupExists(groupId);
        requireDraftForUpdate(group.status(), "RULE_FILTER_GROUP_FROZEN", "条件组");
        String value = validateCondition(request.fieldName(), request.operator(), request.value());
        var condition = new FilterCondition(null, groupId, request.fieldName(), request.operator(),
                value, request.displayOrder() == null ? 0 : request.displayOrder(), null, null, null);
        return toConditionResponse(filterConditionMapper.insert(condition));
    }

    /**
     * 更新条件叶子：乐观锁 {@code rowVersion} 条件更新（冲突 409）；字段/操作符/value 同创建校验。
     * 父条件组非 DRAFT（FROZEN 内容不可变）时拒绝 409（账务红线第 5 条）。
     */
    @Transactional
    public FilterConditionResponse updateCondition(Long groupId, Long conditionId,
                                                   FilterConditionUpdateRequest request) {
        var group = requireGroupExists(groupId);
        requireDraftForUpdate(group.status(), "RULE_FILTER_GROUP_FROZEN", "条件组");
        var existing = requireConditionExists(groupId, conditionId);
        String value = validateCondition(request.fieldName(), request.operator(), request.value());
        var updated = new FilterCondition(conditionId, groupId, request.fieldName(), request.operator(),
                value, request.displayOrder() == null ? existing.displayOrder() : request.displayOrder(),
                request.rowVersion(), null, null);
        int rows = filterConditionMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("RULE_FILTER_CONDITION_VERSION_CONFLICT",
                    "条件已被其他操作更新，请刷新后重试");
        }
        return toConditionResponse(requireConditionExists(groupId, conditionId));
    }

    @Transactional
    public void deleteCondition(Long groupId, Long conditionId) {
        var group = requireGroupExists(groupId);
        requireDraftForUpdate(group.status(), "RULE_FILTER_GROUP_FROZEN", "条件组");
        requireConditionExists(groupId, conditionId);
        filterConditionMapper.deleteById(conditionId);
    }

    // ===== 字段元数据白名单 =====

    @Transactional(readOnly = true)
    public List<FilterFieldMetaResponse> listFields() {
        return filterFieldMetaMapper.selectAll().stream()
                .map(FilterGroupService::toFieldResponse)
                .toList();
    }

    // ===== 私有辅助 =====

    /**
     * 条件校验：操作符合法 → 字段名在白名单 → 按操作符校验 value 格式；
     * 返回归一化后的条件值（IS_NULL/NOT_NULL 存空，其余去除首尾空白）。
     */
    private String validateCondition(String fieldName, String operator, String value) {
        if (!OPERATORS.contains(operator)) {
            throw BizException.badRequest("RULE_FILTER_CONDITION_INVALID_OPERATOR",
                    "非法操作符：" + operator
                            + "（须为 EQ/NE/GT/GE/LT/LE/BETWEEN/IN/LIKE/CONTAINS/IS_NULL/NOT_NULL 之一）");
        }
        if (filterFieldMetaMapper.selectByFieldName(fieldName).isEmpty()) {
            throw BizException.badRequest("RULE_FILTER_FIELD_NOT_ALLOWED",
                    "字段名不在元数据白名单内：" + fieldName);
        }
        if (NO_VALUE_OPERATORS.contains(operator)) {
            // IS_NULL/NOT_NULL：值忽略，存空
            return null;
        }

        String trimmed = value == null ? null : value.trim();
        if (trimmed == null || trimmed.isEmpty()) {
            throw BizException.badRequest("RULE_FILTER_CONDITION_VALUE_REQUIRED",
                    "操作符 " + operator + " 需要条件值");
        }
        if ("BETWEEN".equals(operator)) {
            String[] parts = trimmed.split(",", -1);
            if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                throw BizException.badRequest("RULE_FILTER_CONDITION_VALUE_FORMAT",
                        "BETWEEN 条件值须为两值以半角逗号分隔：" + trimmed);
            }
        } else if ("IN".equals(operator)) {
            String[] parts = trimmed.split(",", -1);
            for (String part : parts) {
                if (part.isBlank()) {
                    throw BizException.badRequest("RULE_FILTER_CONDITION_VALUE_FORMAT",
                            "IN 条件值须为逗号分隔的多个值，且不得有空项：" + trimmed);
                }
            }
        }
        // EQ/NE/GT/GE/LT/LE/LIKE/CONTAINS 为单值，仅要求非空即可
        return trimmed;
    }

    private FilterGroup requireGroupExists(Long id) {
        return filterGroupMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("RULE_FILTER_GROUP_NOT_FOUND",
                        "条件组不存在：id=" + id));
    }

    private FilterCondition requireConditionExists(Long groupId, Long conditionId) {
        var condition = filterConditionMapper.selectById(conditionId);
        if (condition.isEmpty() || !condition.get().groupId().equals(groupId)) {
            throw BizException.notFound("RULE_FILTER_CONDITION_NOT_FOUND",
                    "条件不存在：groupId=" + groupId + ", conditionId=" + conditionId);
        }
        return condition.get();
    }

    private void validateParentGroup(Long parentGroupId, Long selfId) {
        if (parentGroupId == null) {
            return;
        }
        if (selfId != null && parentGroupId.equals(selfId)) {
            throw BizException.badRequest("RULE_FILTER_GROUP_PARENT_SELF",
                    "父条件组不能是条件组自身：id=" + selfId);
        }
        if (filterGroupMapper.selectById(parentGroupId).isEmpty()) {
            throw BizException.badRequest("RULE_FILTER_GROUP_PARENT_NOT_FOUND",
                    "父条件组不存在：id=" + parentGroupId);
        }
    }

    private static void validatePeriod(LocalDate effectiveFrom, LocalDate effectiveTo) {
        if (effectiveFrom == null) {
            throw BizException.badRequest("RULE_FILTER_GROUP_INVALID_PERIOD", "effectiveFrom 不能为空");
        }
        if (effectiveTo != null && !effectiveFrom.isBefore(effectiveTo)) {
            throw BizException.badRequest("RULE_FILTER_GROUP_INVALID_PERIOD",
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

    private static FilterGroupResponse toResponse(FilterGroup group) {
        return new FilterGroupResponse(group.id(), group.code(), group.name(), group.logic(),
                group.parentGroupId(), group.status(), group.effectiveFrom(), group.effectiveTo(),
                group.rowVersion(), group.createdAt(), group.updatedAt());
    }

    private static FilterConditionResponse toConditionResponse(FilterCondition condition) {
        return new FilterConditionResponse(condition.id(), condition.groupId(), condition.fieldName(),
                condition.operator(), condition.value(), condition.displayOrder(), condition.rowVersion(),
                condition.createdAt(), condition.updatedAt());
    }

    private static FilterFieldMetaResponse toFieldResponse(FilterFieldMeta field) {
        return new FilterFieldMetaResponse(field.id(), field.fieldName(), field.fieldType(),
                field.description(), field.length(), field.precision());
    }
}
