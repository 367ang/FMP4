package com.fmp.accounting.rule.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.rule.api.ReleaseResponse;
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.domain.MappingDef;
import com.fmp.accounting.rule.domain.MappingItem;
import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterFieldMetaMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
import com.fmp.accounting.rule.infra.MappingDefMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.rule.infra.ReleaseMapper;
import com.fmp.accounting.shared.api.BizException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 规则发布快照用例（P2-14）：冻结生成不可变 {@code rule_release} + 解冻回草稿 + 版本查询。
 *
 * <p>单表模型（本票口径）：配置头保存稳定业务标识，{@code rule_release} 快照承载历史；
 * 冻结将当前内容打包为 {@code content_json}（filter_group 含子组+条件完整树，mapping_def 含头+映射行），
 * 依赖版本打包进 {@code dependency_json}（filter_group 依赖 filter_field_meta 字段定义，
 * mapping_def 依赖 value_set 头+值项）；解冻即状态 FROZEN→DRAFT（CAS），不新建行。
 *
 * <p>{@code content_hash} 为 content_json 规范序列化（Map 键有序 + 列表稳定排序）后的
 * SHA-256 十六进制 64 字符，同内容可复现（账务红线第 4/8 条）；状态迁移均走
 * 前置状态 + {@code row_version} 条件更新（账务红线第 5 条）。
 *
 * <p>运行时不得回查“当前最新”：本票只提供冻结/解冻/查询 API，P3/P4 执行批次显式引用 release_id。
 *
 * <p>P2-16 起冻结前先执行 {@link ConfigValidateService} 完整性校验（概设 §5.3），
 * 不通过则以 422 统一错误体（{@code details.errors}）拒绝冻结，通过才写快照 + 状态迁移。
 */
@Service
public class RuleReleaseService {

    /** 支持冻结/解冻的配置类型（本票两类） */
    private static final Set<String> CONFIG_TYPES = Set.of("filter_group", "mapping_def");

    /** 状态迁移 CAS 前置/目标状态（与 rule 模块 ConfigStatus 一致） */
    private static final String DRAFT = "DRAFT";
    private static final String FROZEN = "FROZEN";

    /** 无登录上下文时的操作人缺省值 */
    private static final String DEFAULT_OPERATOR = "system";

    /**
     * 规范 JSON 序列化器：启用 Map 键排序；配合 {@link LinkedHashMap} 固定键顺序与稳定列表排序，
     * 保证同一内容序列化字节稳定（content_hash 可复现）。
     */
    private static final ObjectMapper CANONICAL_JSON = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private final FilterGroupMapper filterGroupMapper;
    private final FilterConditionMapper filterConditionMapper;
    private final FilterFieldMetaMapper filterFieldMetaMapper;
    private final MappingDefMapper mappingDefMapper;
    private final MappingItemMapper mappingItemMapper;
    private final ValueSetMapper valueSetMapper;
    private final ValueSetItemMapper valueSetItemMapper;
    private final ReleaseMapper releaseMapper;
    private final ConfigValidateService configValidateService;

    public RuleReleaseService(FilterGroupMapper filterGroupMapper,
                              FilterConditionMapper filterConditionMapper,
                              FilterFieldMetaMapper filterFieldMetaMapper,
                              MappingDefMapper mappingDefMapper,
                              MappingItemMapper mappingItemMapper,
                              ValueSetMapper valueSetMapper,
                              ValueSetItemMapper valueSetItemMapper,
                              ReleaseMapper releaseMapper,
                              ConfigValidateService configValidateService) {
        this.filterGroupMapper = filterGroupMapper;
        this.filterConditionMapper = filterConditionMapper;
        this.filterFieldMetaMapper = filterFieldMetaMapper;
        this.mappingDefMapper = mappingDefMapper;
        this.mappingItemMapper = mappingItemMapper;
        this.valueSetMapper = valueSetMapper;
        this.valueSetItemMapper = valueSetItemMapper;
        this.releaseMapper = releaseMapper;
        this.configValidateService = configValidateService;
    }

    /**
     * 冻结：打包内容与依赖 → 计算 content_hash → 状态 CAS（DRAFT→FROZEN）→ 写 rule_release。
     * FROZEN 重复冻结 409；空内容 400；对象不存在 404。
     */
    @Transactional
    public ReleaseResponse freeze(String configType, Long configId, String operator) {
        requireConfigType(configType);
        String op = normalizeOperator(operator);
        return "filter_group".equals(configType)
                ? freezeFilterGroup(configId, op)
                : freezeMapping(configId, op);
    }

    /**
     * 解冻：状态 CAS（FROZEN→DRAFT），行回到可编辑；旧内容已由冻结快照保留，不新建行。
     */
    @Transactional
    public void unfreeze(String configType, Long configId, String operator) {
        requireConfigType(configType);
        if ("filter_group".equals(configType)) {
            FilterGroup group = requireGroup(configId);
            if (!FROZEN.equals(group.status())) {
                throw BizException.conflict("RULE_RELEASE_NOT_FROZEN",
                        "条件组未冻结，无需解冻：id=" + configId + ", status=" + group.status());
            }
            int rows = filterGroupMapper.updateStatus(configId, group.rowVersion(), FROZEN, DRAFT);
            if (rows == 0) {
                throw BizException.conflict("RULE_RELEASE_VERSION_CONFLICT",
                        "条件组已被其他操作更新，请刷新后重试");
            }
            return;
        }
        MappingDef def = requireMapping(configId);
        if (!FROZEN.equals(def.status())) {
            throw BizException.conflict("RULE_RELEASE_NOT_FROZEN",
                    "映射定义未冻结，无需解冻：id=" + configId + ", status=" + def.status());
        }
        int rows = mappingDefMapper.updateStatus(configId, def.rowVersion(), FROZEN, DRAFT);
        if (rows == 0) {
            throw BizException.conflict("RULE_RELEASE_VERSION_CONFLICT",
                    "映射定义已被其他操作更新，请刷新后重试");
        }
    }

    /**
     * 查询配置线全部快照（version_no 倒序，最新在前）。
     */
    @Transactional(readOnly = true)
    public List<ReleaseResponse> listReleases(String configType, Long configId) {
        return releaseMapper.selectByConfig(configType, configId).stream()
                .map(RuleReleaseService::toResponse)
                .toList();
    }

    /**
     * 最新冻结快照：快照仅由冻结生成（天然代表 FROZEN 状态），
     * 列表按 version_no 倒序，首项即当前生效版本。
     */
    @Transactional(readOnly = true)
    public Optional<Release> latestFrozen(String configType, Long configId) {
        return releaseMapper.selectByConfig(configType, configId).stream().findFirst();
    }

    // ===== 冻结（filter_group） =====

    private ReleaseResponse freezeFilterGroup(Long configId, String operator) {
        FilterGroup group = requireGroup(configId);
        requireDraft(group.status(), "条件组", configId);
        requireValidated("filter_group", configId);

        SortedSet<String> fieldNames = new TreeSet<>();
        Map<String, Object> content = buildGroupContent(group, fieldNames);

        String contentJson = toCanonical(content);
        String dependencyJson = toCanonical(buildGroupDependency(fieldNames));
        int versionNo = nextVersion("filter_group", configId);
        Release release = new Release(null, "filter_group", configId, versionNo,
                contentJson, sha256(contentJson), dependencyJson,
                group.effectiveFrom(), group.effectiveTo(), operator, null);

        int rows = filterGroupMapper.updateStatus(configId, group.rowVersion(), DRAFT, FROZEN);
        if (rows == 0) {
            throw BizException.conflict("RULE_RELEASE_VERSION_CONFLICT",
                    "条件组已被其他操作更新，请刷新后重试");
        }
        return insertRelease(release);
    }

    /**
     * 递归构建条件组 AST 内容（头 + 条件叶子 + 子组），并收集全部引用字段名。
     */
    private Map<String, Object> buildGroupContent(FilterGroup group, SortedSet<String> fieldNames) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("code", group.code());
        content.put("name", group.name());
        content.put("logic", group.logic());

        List<Map<String, Object>> conditions = new ArrayList<>();
        for (FilterCondition condition : filterConditionMapper.selectByGroupId(group.id())) {
            fieldNames.add(condition.fieldName());
            Map<String, Object> conditionMap = new LinkedHashMap<>();
            conditionMap.put("fieldName", condition.fieldName());
            conditionMap.put("operator", condition.operator());
            conditionMap.put("value", condition.value());
            conditionMap.put("displayOrder", condition.displayOrder());
            conditions.add(conditionMap);
        }
        content.put("conditions", conditions);

        List<Map<String, Object>> subGroups = new ArrayList<>();
        for (FilterGroup child : filterGroupMapper.selectByParentGroupId(group.id())) {
            subGroups.add(buildGroupContent(child, fieldNames));
        }
        content.put("subGroups", subGroups);
        return content;
    }

    /**
     * 条件组依赖快照：内联被引用字段的元数据定义（按字段名升序）。
     */
    private Map<String, Object> buildGroupDependency(SortedSet<String> fieldNames) {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (String fieldName : fieldNames) {
            filterFieldMetaMapper.selectByFieldName(fieldName).ifPresent(meta -> {
                Map<String, Object> fieldMap = new LinkedHashMap<>();
                fieldMap.put("fieldName", meta.fieldName());
                fieldMap.put("fieldType", meta.fieldType());
                fieldMap.put("description", meta.description());
                fields.add(fieldMap);
            });
        }
        Map<String, Object> dependency = new LinkedHashMap<>();
        dependency.put("fields", fields);
        return dependency;
    }

    // ===== 冻结（mapping_def） =====

    private ReleaseResponse freezeMapping(Long configId, String operator) {
        MappingDef def = requireMapping(configId);
        requireDraft(def.status(), "映射定义", configId);
        requireValidated("mapping_def", configId);

        List<MappingItem> items = mappingItemMapper.selectByMappingId(configId);

        String contentJson = toCanonical(buildMappingContent(def, items));
        String dependencyJson = toCanonical(buildMappingDependency(items));
        int versionNo = nextVersion("mapping_def", configId);
        Release release = new Release(null, "mapping_def", configId, versionNo,
                contentJson, sha256(contentJson), dependencyJson,
                def.effectiveFrom(), def.effectiveTo(), operator, null);

        int rows = mappingDefMapper.updateStatus(configId, def.rowVersion(), DRAFT, FROZEN);
        if (rows == 0) {
            throw BizException.conflict("RULE_RELEASE_VERSION_CONFLICT",
                    "映射定义已被其他操作更新，请刷新后重试");
        }
        return insertRelease(release);
    }

    private Map<String, Object> buildMappingContent(MappingDef def, List<MappingItem> items) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("code", def.code());
        content.put("name", def.name());
        List<Map<String, Object>> itemList = new ArrayList<>();
        for (MappingItem item : items) {
            Map<String, Object> itemMap = new LinkedHashMap<>();
            itemMap.put("targetField", item.targetField());
            itemMap.put("valueMethod", item.valueMethod());
            itemMap.put("sourceField", item.sourceField());
            itemMap.put("constantValue", item.constantValue());
            itemMap.put("valueSetId", item.valueSetId());
            itemMap.put("symbol", item.symbol());
            itemMap.put("concatOrder", item.concatOrder());
            itemMap.put("displayOrder", item.displayOrder());
            itemList.add(itemMap);
        }
        content.put("items", itemList);
        return content;
    }

    /**
     * 映射依赖快照：内联被引用值集头 + 值项（按值集 ID 升序；值项按显示顺序、编码升序）。
     */
    private Map<String, Object> buildMappingDependency(List<MappingItem> items) {
        TreeSet<Long> valueSetIds = items.stream()
                .map(MappingItem::valueSetId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new));

        List<Map<String, Object>> valueSets = new ArrayList<>();
        for (Long valueSetId : valueSetIds) {
            valueSetMapper.selectById(valueSetId).ifPresent(vs -> {
                Map<String, Object> valueSetMap = new LinkedHashMap<>();
                valueSetMap.put("id", vs.id());
                valueSetMap.put("code", vs.code());
                valueSetMap.put("name", vs.name());
                valueSetMap.put("definitionType", vs.definitionType());
                valueSetMap.put("version", vs.version());
                valueSetMap.put("effectiveFrom", localDateText(vs.effectiveFrom()));
                valueSetMap.put("effectiveTo", localDateText(vs.effectiveTo()));

                List<Map<String, Object>> valueItems = new ArrayList<>();
                for (ValueSetItem item : valueSetItemMapper.selectByValueSetId(valueSetId)) {
                    Map<String, Object> itemMap = new LinkedHashMap<>();
                    itemMap.put("itemCode", item.itemCode());
                    itemMap.put("itemLabel", item.itemLabel());
                    itemMap.put("displayOrder", item.displayOrder());
                    itemMap.put("enabled", item.enabled());
                    itemMap.put("version", item.version());
                    itemMap.put("effectiveFrom", localDateText(item.effectiveFrom()));
                    itemMap.put("effectiveTo", localDateText(item.effectiveTo()));
                    valueItems.add(itemMap);
                }
                valueSetMap.put("items", valueItems);
                valueSets.add(valueSetMap);
            });
        }
        Map<String, Object> dependency = new LinkedHashMap<>();
        dependency.put("valueSets", valueSets);
        return dependency;
    }

    // ===== 私有辅助 =====

    private ReleaseResponse insertRelease(Release release) {
        try {
            releaseMapper.insert(release);
        } catch (DuplicateKeyException e) {
            // 并发兜底：(config_type, config_id, version_no) 唯一冲突，事务已中止，仅抛语义化 409
            throw BizException.conflict("RULE_RELEASE_VERSION_CONFLICT", "快照版本号冲突，请重试");
        }
        return releaseMapper.selectByConfig(release.configType(), release.configId()).stream()
                .filter(r -> r.versionNo().equals(release.versionNo()))
                .findFirst()
                .map(RuleReleaseService::toResponse)
                .orElseThrow(() -> new IllegalStateException("快照插入后读取失败"));
    }

    private int nextVersion(String configType, Long configId) {
        Integer max = releaseMapper.selectMaxVersionNo(configType, configId);
        return max == null ? 1 : max + 1;
    }

    private FilterGroup requireGroup(Long configId) {
        return filterGroupMapper.selectById(configId)
                .orElseThrow(() -> BizException.notFound("RULE_RELEASE_CONFIG_NOT_FOUND",
                        "条件组不存在：id=" + configId));
    }

    private MappingDef requireMapping(Long configId) {
        return mappingDefMapper.selectById(configId)
                .orElseThrow(() -> BizException.notFound("RULE_RELEASE_CONFIG_NOT_FOUND",
                        "映射定义不存在：id=" + configId));
    }

    /**
     * 冻结前完整性校验（P2-16）：不通过则 422 拒绝冻结并返回校验明细（{@code details.errors}）。
     */
    private void requireValidated(String configType, Long configId) {
        var validation = configValidateService.validate(configType, configId);
        if (!validation.valid()) {
            throw BizException.unprocessable("RULE_VALIDATE_FAILED", "冻结前完整性校验未通过",
                    Map.of("errors", List.copyOf(validation.errors())));
        }
    }

    private static void requireDraft(String status, String label, Long configId) {
        if (FROZEN.equals(status)) {
            throw BizException.conflict("RULE_RELEASE_ALREADY_FROZEN",
                    label + "已冻结，请勿重复冻结：id=" + configId);
        }
        if (!DRAFT.equals(status)) {
            throw BizException.conflict("RULE_RELEASE_NOT_DRAFT",
                    "仅 DRAFT 状态可冻结：id=" + configId + ", status=" + status);
        }
    }

    private static void requireConfigType(String configType) {
        if (configType == null || !CONFIG_TYPES.contains(configType)) {
            throw BizException.badRequest("RULE_RELEASE_INVALID_CONFIG_TYPE",
                    "configType 须为 filter_group/mapping_def 之一：" + configType);
        }
    }

    private static String normalizeOperator(String operator) {
        if (operator == null || operator.isBlank()) {
            return DEFAULT_OPERATOR;
        }
        return operator.trim();
    }

    private static String localDateText(java.time.LocalDate date) {
        return date == null ? null : date.toString();
    }

    /**
     * 规范序列化：Map 键排序 + 固定键顺序 + 稳定列表顺序，同一内容产出同一字节串。
     */
    private static String toCanonical(Object value) {
        try {
            return CANONICAL_JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("发布快照 JSON 序列化失败", e);
        }
    }

    /**
     * SHA-256 十六进制 64 字符（小写）。
     */
    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }

    private static ReleaseResponse toResponse(Release release) {
        return new ReleaseResponse(release.releaseId(), release.configType(), release.configId(),
                release.versionNo(), release.contentJson(), release.contentHash(), release.dependencyJson(),
                release.effectiveFrom(), release.effectiveTo(), release.operator(), release.createdAt());
    }
}
