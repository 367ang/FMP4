package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.api.EventSourceCreateRequest;
import com.fmp.accounting.rule.api.EventSourcePreviewRequest;
import com.fmp.accounting.rule.api.EventSourcePreviewResponse;
import com.fmp.accounting.rule.api.EventSourceResponse;
import com.fmp.accounting.rule.api.EventSourceUpdateRequest;
import com.fmp.accounting.rule.api.ReleaseResponse;
import com.fmp.accounting.rule.domain.EventSource;
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterEvaluator;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.rule.domain.SqlGuard;
import com.fmp.accounting.rule.domain.SqlGuardException;
import com.fmp.accounting.rule.infra.EventSourceMapper;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterFieldMetaMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.CanonicalJson;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 事件来源用例（P4-01BE）：两模式 CRUD + 冻结/解冻（rule_release 快照）+ 校验/样本预览。
 *
 * <p>模式语义（概要设计 §5.4）：模式一 {@code TARGET_TABLE} 绑定单张 {@code v_tgt_*}
 * 逻辑视图 + 单一可选筛选条件（经既有 {@link FilterEvaluator} 结构化 AST 解释，不另写
 * 条件解释器）；模式二 {@code SQL_VIEW} 以基准视图锚定，受限 SQL 关联其他目标表视图，
 * 账务基于查询行创建、回写回基准目标表。逆向账务不通过来源条件表达（由冲销事件承载，包 02/10）。
 *
 * <p>绑定身份（source_mode/target_type/base_view）一经创建不可变（data_rule.interface_id 先例）；
 * 状态复用 rule 模块 ConfigStatus（DRAFT/FROZEN/DISABLED），冻结/解冻均为
 * 前置状态 + row_version CAS（账务红线第 5 条）；解冻为原地 FROZEN→DRAFT
 * （lead 2026-11-22 裁决：与 P2/P3 先例一致，「复制新草稿」的产品语义由快照历史保留满足）。
 *
 * <p>冻结把来源内容写入 rule_release（config_type='event_source'）：模式二 SQL 文本与
 * SHA-256 哈希内联 content_json（账务红线第 4 条 + 概要设计 §5.4-5「冻结后 SQL 文本进入快照
 * 并记录哈希」）；模式一筛选组完整树内联 dependency_json。历史版本经快照保留可查。
 *
 * <p>校验/预览：模式二冻结前全链校验（静态 + EXPLAIN + 主键 + 扇出）归
 * {@link EventSourceSqlService}；保存（创建/更新）时执行静态层校验与 EXPLAIN
 * （安全框架 8 项，坏 SQL 不可入库）；样本预览经同一受限只读通道执行（不写正式账）。
 */
@Service
public class EventSourceService {

    /** 配置状态缺省值：创建一律 DRAFT，状态由冻结/解冻专用端点变更（账务红线第 5 条） */
    private static final String DEFAULT_STATUS = "DRAFT";

    private static final String DRAFT = "DRAFT";
    private static final String FROZEN = "FROZEN";

    /** 基准目标类型值域按目标层注册视图动态放宽（baseView 与 targetType 匹配即放行，expand-only） */
    private static final String TARGET_TYPE_PREFIX = "v_tgt_";

    /** 事件来源冻结快照配置类型 */
    public static final String CONFIG_TYPE_EVENT_SOURCE = "event_source";

    /** 无登录上下文时的操作人缺省值（与 RuleReleaseService 一致） */
    private static final String DEFAULT_OPERATOR = "system";

    private final EventSourceMapper eventSourceMapper;
    private final EventSourceSqlService eventSourceSqlService;
    private final RuleDependencySnapshotService ruleDependencySnapshotService;
    private final ReleaseSnapshotService releaseSnapshotService;
    private final FilterGroupMapper filterGroupMapper;
    private final FilterConditionMapper filterConditionMapper;
    private final FilterFieldMetaMapper filterFieldMetaMapper;

    public EventSourceService(EventSourceMapper eventSourceMapper,
                              EventSourceSqlService eventSourceSqlService,
                              RuleDependencySnapshotService ruleDependencySnapshotService,
                              ReleaseSnapshotService releaseSnapshotService,
                              FilterGroupMapper filterGroupMapper,
                              FilterConditionMapper filterConditionMapper,
                              FilterFieldMetaMapper filterFieldMetaMapper) {
        this.eventSourceMapper = eventSourceMapper;
        this.eventSourceSqlService = eventSourceSqlService;
        this.ruleDependencySnapshotService = ruleDependencySnapshotService;
        this.releaseSnapshotService = releaseSnapshotService;
        this.filterGroupMapper = filterGroupMapper;
        this.filterConditionMapper = filterConditionMapper;
        this.filterFieldMetaMapper = filterFieldMetaMapper;
    }

    // ===== 查询 =====

    @Transactional(readOnly = true)
    public PageResponse<EventSourceResponse> page(String codeLike, String nameLike,
                                                  String sortField, String sortOrder, PageRequest pageRequest) {
        long total = eventSourceMapper.count(codeLike, nameLike);
        var list = eventSourceMapper
                .selectPage(codeLike, nameLike, sortField, sortOrder,
                        pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(EventSourceService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    @Transactional(readOnly = true)
    public EventSourceResponse get(Long id) {
        return toResponse(requireSource(id));
    }

    // ===== 创建 =====

    /**
     * 创建事件来源：一律 DRAFT；requestId 幂等重放返回首次结果；code 全局唯一；
     * 绑定身份校验（模式/目标类型/基准视图，一经创建不可变）；模式二保存前先过
     * SqlGuard 静态校验 + EXPLAIN（安全框架 8 项，坏 SQL 不可入库）。
     */
    @Transactional
    public EventSourceResponse create(EventSourceCreateRequest request) {
        validateBindingIdentity(request.sourceMode(), request.targetType(), request.baseView());
        validateModePayload(request.sourceMode(), request.baseView(), request.filterGroupId(), request.customSql());

        var existing = eventSourceMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            // 幂等重放：同一 requestId 返回首次创建结果
            return toResponse(existing.get());
        }
        if (eventSourceMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("RULE_EVENT_SOURCE_CODE_DUPLICATED",
                    "事件来源编码已存在：" + request.code());
        }

        try {
            var source = new EventSource(null, request.code(), request.name(), request.description(),
                    request.sourceMode(), request.targetType(), request.baseView(),
                    request.filterGroupId(), request.customSql(), DEFAULT_STATUS, request.requestId(),
                    null, null, null);
            eventSourceMapper.insert(source);
            return toResponse(eventSourceMapper.selectByCode(request.code()).orElseThrow());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突
            throw BizException.conflict("RULE_EVENT_SOURCE_CODE_DUPLICATED",
                    "事件来源编码已存在：" + request.code());
        }
    }

    // ===== 更新 =====

    /**
     * 更新事件来源：仅 DRAFT 可编辑（FROZEN 内容不可变，账务红线第 5 条）；乐观锁 rowVersion
     * 条件更新（冲突 409）；绑定身份不在更新范围（一经创建不可变）；模式二改 SQL 时重新静态校验。
     */
    @Transactional
    public EventSourceResponse update(Long id, EventSourceUpdateRequest request) {
        var existing = requireSource(id);
        if (FROZEN.equals(existing.status())) {
            throw BizException.conflict("RULE_EVENT_SOURCE_FROZEN",
                    "事件来源已冻结，内容不可修改，请先解冻：id=" + id);
        }
        validateModePayload(existing.sourceMode(), existing.baseView(), request.filterGroupId(), request.customSql());

        int rows = eventSourceMapper.update(new EventSource(existing.id(), existing.code(),
                request.name(), request.description(), existing.sourceMode(), existing.targetType(),
                existing.baseView(), request.filterGroupId(), request.customSql(), existing.status(),
                existing.requestId(), existing.rowVersion(), existing.createdAt(), existing.updatedAt()));
        if (rows == 0) {
            throw BizException.conflict("RULE_EVENT_SOURCE_VERSION_CONFLICT",
                    "事件来源已被其他操作更新，请刷新后重试");
        }
        return toResponse(eventSourceMapper.selectById(id).orElseThrow());
    }

    /**
     * 删除事件来源：仅 DRAFT 可删（被会计事件引用的约束由包 02 建立引用关系后收紧）。
     */
    @Transactional
    public void delete(Long id) {
        var existing = requireSource(id);
        if (FROZEN.equals(existing.status())) {
            throw BizException.conflict("RULE_EVENT_SOURCE_FROZEN",
                    "事件来源已冻结，不可删除，请先解冻：id=" + id);
        }
        eventSourceMapper.deleteById(id);
    }

    // ===== 冻结前校验 =====

    /**
     * 冻结前校验明细（收集式，空 = 通过）：
     * 模式一——基准视图在白名单、筛选组存在；模式二——{@link EventSourceSqlService} 全链
     * （静态语法/表白名单/基准锚定/EXPLAIN 代价/主键列/扇出探测）。
     */
    @Transactional(readOnly = true)
    public List<String> validateForFreeze(EventSource source) {
        List<String> errors = new ArrayList<>();
        Set<String> views = eventSourceSqlService.targetViews();
        if (views.stream().noneMatch(v -> v.equalsIgnoreCase(source.baseView()))) {
            errors.add("基准视图不在目标层 v_tgt_* 白名单内：" + source.baseView());
            return errors;
        }
        if (EventSource.MODE_TARGET_TABLE.equals(source.sourceMode())) {
            if (source.filterGroupId() != null
                    && !ruleDependencySnapshotService.filterGroupExists(source.filterGroupId())) {
                errors.add("筛选条件组不存在：filterGroupId=" + source.filterGroupId());
            }
            return errors;
        }
        return eventSourceSqlService.validateSqlView(source);
    }

    /**
     * 校验端点：按主键取来源后执行 {@link #validateForFreeze}（无副作用，不写库）。
     */
    @Transactional(readOnly = true)
    public List<String> validate(Long id) {
        return validateForFreeze(requireSource(id));
    }

    // ===== 冻结 / 解冻 =====

    /**
     * 冻结：冻结前校验（422 拒绝）→ 打包内容与依赖 → 状态 CAS（DRAFT→FROZEN）→
     * 写 rule_release 不可变快照（config_type='event_source'）。
     */
    @Transactional
    public ReleaseResponse freeze(Long id, String operator) {
        var source = requireSource(id);
        requireDraft(source, id);

        List<String> errors = validateForFreeze(source);
        if (!errors.isEmpty()) {
            throw BizException.unprocessable("RULE_EVENT_SOURCE_VALIDATE_FAILED",
                    "冻结前完整性校验未通过", Map.of("errors", List.copyOf(errors)));
        }

        Map<String, Object> content = buildContent(source);
        Map<String, Object> dependency = buildDependency(source);
        Long releaseId = releaseSnapshotService.snapshot(CONFIG_TYPE_EVENT_SOURCE, id,
                content, dependency, normalizeOperator(operator));

        int rows = eventSourceMapper.updateStatus(id, source.rowVersion(), DRAFT, FROZEN);
        if (rows == 0) {
            throw BizException.conflict("RULE_EVENT_SOURCE_VERSION_CONFLICT",
                    "事件来源已被其他操作更新，请刷新后重试");
        }
        // Release 为 record 无 setter，快照主键由序列生成不回填：按配置线重查（version_no 倒序，首项即本次）
        return toReleaseResponse(releaseSnapshotService.listSnapshots(CONFIG_TYPE_EVENT_SOURCE, id).stream()
                .filter(r -> r.releaseId().equals(releaseId))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("快照插入后读取失败")));
    }

    /**
     * 解冻：状态 CAS（FROZEN→DRAFT，原地，lead 2026-11-22 裁决）；
     * 冻结内容已由 rule_release 快照保留，历史版本可查。
     */
    @Transactional
    public void unfreeze(Long id, String operator) {
        var source = requireSource(id);
        if (!FROZEN.equals(source.status())) {
            throw BizException.conflict("RULE_EVENT_SOURCE_NOT_FROZEN",
                    "事件来源未冻结，无需解冻：id=" + id + ", status=" + source.status());
        }
        int rows = eventSourceMapper.updateStatus(id, source.rowVersion(), FROZEN, DRAFT);
        if (rows == 0) {
            throw BizException.conflict("RULE_EVENT_SOURCE_VERSION_CONFLICT",
                    "事件来源已被其他操作更新，请刷新后重试");
        }
    }

    /**
     * 查询配置线全部快照（version_no 倒序，最新在前；历史版本保留可查，红线第 4 条）。
     */
    @Transactional(readOnly = true)
    public List<ReleaseResponse> listReleases(Long id) {
        requireSource(id);
        return releaseSnapshotService.listSnapshots(CONFIG_TYPE_EVENT_SOURCE, id).stream()
                .map(EventSourceService::toReleaseResponse)
                .toList();
    }

    // ===== 样本预览 =====

    /**
     * 样本预览（不写正式账，只读事务）：模式一经基准视图取样本行 + {@link FilterEvaluator}
     * 内存过滤（复用条件组求值，无 SQL 拼接）；模式二走受限只读通道（绑定变量 + 超时 + 行数上限）。
     */
    @Transactional(readOnly = true)
    public EventSourcePreviewResponse preview(Long id, EventSourcePreviewRequest request) {
        var source = requireSource(id);
        int maxRows = request.maxRows() == null ? 20
                : Math.min(request.maxRows(), EventSourceSqlService.MAX_PREVIEW_ROWS);
        List<Object> params = request.params() == null ? List.of() : List.copyOf(request.params());
        if (EventSource.MODE_TARGET_TABLE.equals(source.sourceMode())) {
            return previewTargetTable(source, maxRows);
        }
        return toPreviewResponse(eventSourceSqlService.query(source.customSql(), params, maxRows));
    }

    /**
     * 模式一预览：基准视图白名单校验 → 全列样本（受限只读通道）→ 筛选条件内存求值过滤。
     * 样本窗口取 {@link EventSourceSqlService#MAX_PREVIEW_ROWS}（预览本质是样本，窗口内过滤
     * 后再按请求 maxRows 截断返回——避免返回上限先截断候选集导致条件命中遗漏）。
     */
    private EventSourcePreviewResponse previewTargetTable(EventSource source, int maxRows) {
        Set<String> views = eventSourceSqlService.targetViews();
        if (views.stream().noneMatch(v -> v.equalsIgnoreCase(source.baseView()))) {
            throw BizException.badRequest("RULE_EVENT_SOURCE_INVALID_BASE_VIEW",
                    "基准视图不在目标层 v_tgt_* 白名单内：" + source.baseView());
        }
        var sample = eventSourceSqlService.query("SELECT * FROM " + source.baseView(),
                List.of(), EventSourceSqlService.MAX_PREVIEW_ROWS);
        if (source.filterGroupId() == null) {
            return toPreviewResponse(sample);
        }
        // 条件组求值：行值以列名为键（FilterEvaluator 行值转换支持十进制字符串/日期文本）
        List<FilterGroup> groups = new ArrayList<>();
        List<FilterCondition> conditions = new ArrayList<>();
        FilterGroup root = loadGroupTree(source.filterGroupId(), groups, conditions, new HashSet<>());
        List<FilterFieldMeta> metas = filterFieldMetaMapper.selectAll();
        List<List<String>> matched = new ArrayList<>();
        for (List<String> row : sample.rows()) {
            Map<String, Object> rowMap = new LinkedHashMap<>();
            for (int i = 0; i < sample.columns().size(); i++) {
                rowMap.put(sample.columns().get(i), row.get(i));
            }
            if (FilterEvaluator.evaluate(root, groups, conditions, metas, rowMap)) {
                if (matched.size() < maxRows) {
                    matched.add(row);
                }
            }
        }
        boolean truncated = sample.truncated() || matched.size() >= maxRows;
        return new EventSourcePreviewResponse(sample.columns(), matched, truncated);
    }

    /**
     * 递归加载条件组树（root + 嵌套子组 + 叶子条件；visited 防环；root 不存在抛 404）。
     */
    private FilterGroup loadGroupTree(Long groupId, List<FilterGroup> groups,
                                      List<FilterCondition> conditions, Set<Long> visited) {
        if (!visited.add(groupId)) {
            return filterGroupMapper.selectById(groupId).orElseThrow();
        }
        FilterGroup group = filterGroupMapper.selectById(groupId)
                .orElseThrow(() -> BizException.notFound("RULE_EVENT_SOURCE_FILTER_GROUP_NOT_FOUND",
                        "筛选条件组不存在：filterGroupId=" + groupId));
        groups.add(group);
        conditions.addAll(filterConditionMapper.selectByGroupId(groupId));
        for (FilterGroup child : filterGroupMapper.selectByParentGroupId(groupId)) {
            loadGroupTree(child.id(), groups, conditions, visited);
        }
        return group;
    }

    // ===== 私有辅助 =====

    /** 绑定身份校验：模式枚举、目标类型值域、基准视图 = v_tgt_<targetType> 且在库内白名单 */
    private void validateBindingIdentity(String sourceMode, String targetType, String baseView) {
        if (!EventSource.MODE_TARGET_TABLE.equals(sourceMode)
                && !EventSource.MODE_SQL_VIEW.equals(sourceMode)) {
            throw BizException.badRequest("RULE_EVENT_SOURCE_INVALID_MODE",
                    "sourceMode 须为 TARGET_TABLE/SQL_VIEW 之一：" + sourceMode);
        }
        // targetType 值域按目标层注册视图动态放宽（包 04 起含 PAY_ORDER_CANCEL 等）：
        // 仅要求 baseView 与 targetType 匹配且视图在白名单内（expand-only，免改约束）
        String normalizedType = targetType == null ? "" : targetType.toLowerCase(Locale.ROOT);
        String expectedView = TARGET_TYPE_PREFIX + normalizedType;
        if (!expectedView.equalsIgnoreCase(baseView)) {
            throw BizException.badRequest("RULE_EVENT_SOURCE_INVALID_BASE_VIEW",
                    "baseView 须与 target_type 匹配（" + expectedView + "）：" + baseView);
        }
        Set<String> views = eventSourceSqlService.targetViews();
        if (views.stream().noneMatch(v -> v.equalsIgnoreCase(baseView))) {
            throw BizException.badRequest("RULE_EVENT_SOURCE_INVALID_BASE_VIEW",
                    "baseView 不在目标层 v_tgt_* 白名单内：" + baseView);
        }
    }

    /**
     * 模式语义校验 + 保存前静态校验：模式一拒绝 SQL、校验筛选组存在；模式二必须提供 SQL，
     * 经 SqlGuard（语法 + 表白名单 + 基准视图锚定）与保存前 EXPLAIN（§5.4-4）。
     */
    private void validateModePayload(String sourceMode, String baseView, Long filterGroupId, String customSql) {
        if (EventSource.MODE_TARGET_TABLE.equals(sourceMode)) {
            if (customSql != null && !customSql.isBlank()) {
                throw BizException.badRequest("RULE_EVENT_SOURCE_SQL_NOT_ALLOWED",
                        "TARGET_TABLE 模式不允许配置受限 SQL");
            }
            if (filterGroupId != null
                    && !ruleDependencySnapshotService.filterGroupExists(filterGroupId)) {
                throw BizException.badRequest("RULE_EVENT_SOURCE_FILTER_GROUP_NOT_FOUND",
                        "筛选条件组不存在：filterGroupId=" + filterGroupId);
            }
            return;
        }
        // SQL_VIEW：筛选条件不适用（范围界定由受限 SQL 承担）
        if (filterGroupId != null) {
            throw BizException.badRequest("RULE_EVENT_SOURCE_FILTER_NOT_ALLOWED",
                    "SQL_VIEW 模式不允许配置筛选条件（范围由受限 SQL 界定）");
        }
        if (customSql == null || customSql.isBlank()) {
            throw BizException.badRequest("RULE_EVENT_SOURCE_SQL_REQUIRED",
                    "SQL_VIEW 模式必须提供受限 SQL");
        }
        try {
            SqlGuard.validateSyntax(customSql);
            SqlGuard.validateTables(customSql, eventSourceSqlService.targetViews());
            // 基准视图锚定：以基准表为基准，账务基于查询行创建、回写回基准目标表（§5.4 模式二）
            Set<String> tables = new LinkedHashSet<>();
            for (String table : SqlGuard.extractTables(customSql)) {
                tables.add(table.toLowerCase(Locale.ROOT));
            }
            if (!tables.contains(baseView.toLowerCase(Locale.ROOT))) {
                throw new SqlGuardException("受限 SQL 必须包含基准视图 " + baseView
                        + "（账务回写回基准目标表）");
            }
        } catch (SqlGuardException e) {
            throw BizException.unprocessable("RULE_EVENT_SOURCE_SQL_INVALID",
                    "受限 SQL 校验未通过：" + e.getMessage(), null);
        }
        // 保存前 EXPLAIN（概要设计 §5.4-4；占位符以 NULL 规划，代价估算与值无关）
        eventSourceSqlService.explain(customSql);
    }

    /** 冻结内容：身份 + 模式语义；模式二 SQL 文本与 SHA-256 哈希内联（红线第 4 条，§5.4-5） */
    private Map<String, Object> buildContent(EventSource source) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("code", source.code());
        content.put("name", source.name());
        content.put("description", source.description());
        content.put("sourceMode", source.sourceMode());
        content.put("targetType", source.targetType());
        content.put("baseView", source.baseView());
        content.put("filterGroupId", source.filterGroupId());
        if (EventSource.MODE_SQL_VIEW.equals(source.sourceMode())) {
            content.put("customSql", source.customSql());
            content.put("sqlHash", CanonicalJson.sha256Hex(source.customSql()));
        }
        return content;
    }

    /** 冻结依赖：模式一内联筛选组完整树（AST 全量）；模式二 SQL 自包含无外部依赖 */
    private Map<String, Object> buildDependency(EventSource source) {
        if (!EventSource.MODE_TARGET_TABLE.equals(source.sourceMode()) || source.filterGroupId() == null) {
            return null;
        }
        Map<String, Object> dependency = new LinkedHashMap<>();
        dependency.put("filterGroup",
                ruleDependencySnapshotService.snapshotFilterGroupTree(source.filterGroupId()));
        return dependency;
    }

    private EventSource requireSource(Long id) {
        return eventSourceMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("RULE_EVENT_SOURCE_NOT_FOUND",
                        "事件来源不存在：id=" + id));
    }

    private static void requireDraft(EventSource source, Long id) {
        if (FROZEN.equals(source.status())) {
            throw BizException.conflict("RULE_EVENT_SOURCE_ALREADY_FROZEN",
                    "事件来源已冻结，请勿重复冻结：id=" + id);
        }
        if (!DRAFT.equals(source.status())) {
            throw BizException.conflict("RULE_EVENT_SOURCE_NOT_DRAFT",
                    "仅 DRAFT 状态可冻结：id=" + id + ", status=" + source.status());
        }
    }

    private static String normalizeOperator(String operator) {
        if (operator == null || operator.isBlank()) {
            return DEFAULT_OPERATOR;
        }
        return operator.trim();
    }

    private static EventSourceResponse toResponse(EventSource source) {
        return new EventSourceResponse(source.id(), source.code(), source.name(), source.description(),
                source.sourceMode(), source.targetType(), source.baseView(), source.filterGroupId(),
                source.customSql(), source.status(), source.rowVersion(), source.createdAt(),
                source.updatedAt());
    }

    private static ReleaseResponse toReleaseResponse(Release release) {
        return new ReleaseResponse(release.releaseId(), release.configType(), release.configId(),
                release.versionNo(), release.contentJson(), release.contentHash(), release.dependencyJson(),
                release.effectiveFrom(), release.effectiveTo(), release.operator(), release.createdAt());
    }

    private static EventSourcePreviewResponse toPreviewResponse(
            EventSourceSqlService.RestrictedResult result) {
        return new EventSourcePreviewResponse(result.columns(), result.rows(), result.truncated());
    }
}
