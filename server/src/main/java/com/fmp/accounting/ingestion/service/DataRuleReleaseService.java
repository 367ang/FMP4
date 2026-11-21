package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.api.DataRuleValidateResponse;
import com.fmp.accounting.ingestion.api.DataRuleVersionResponse;
import com.fmp.accounting.ingestion.domain.DataRule;
import com.fmp.accounting.ingestion.domain.DataRuleField;
import com.fmp.accounting.ingestion.domain.InterfaceDef;
import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import com.fmp.accounting.ingestion.infra.DataRuleFieldMapper;
import com.fmp.accounting.ingestion.infra.DataRuleMapper;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceFieldDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceVersionMapper;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.rule.service.FilterFieldMetaReadService;
import com.fmp.accounting.rule.service.ReleaseSnapshotService;
import com.fmp.accounting.rule.service.RuleDependencySnapshotService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 数据规则发布用例（P3-06：发布生成不可变快照 + 解冻回草稿 + 停用 + 版本查询 + 校验预览，
 * issue #10 验收项 4）。
 *
 * <p>状态机复用 rule 模块 ConfigStatus 字符串值（概要设计 §5.2）：{@code FROZEN} 语义为
 * 「已发布」。发布 {@code DRAFT→FROZEN}；解冻 {@code FROZEN→DRAFT} 且 {@code DISABLED→DRAFT}
 * （停用规则重新编辑的唯一路径，与接口发布 #7 同款）；停用 {@code FROZEN→DISABLED}。
 * 所有状态迁移均走前置状态 + {@code row_version} 条件更新（CAS，账务红线第 5 条），
 * 影响行数为 0 → 409；解冻为原地迁移，不新建行，历史由发布快照保留（issue #10 验收项 4）。
 *
 * <p>发布事务内完成：发布前全量校验（422 + {@code details.errors} 完整明细）→
 * 构建 content_json（规则头 + 字段传递行）/dependency_json（筛选组完整树 + 映射定义头行 +
 * 值集依赖 + 接口绑定 + 目标结构说明，CanonicalJson 单源序列化）→ CAS 迁移状态 →
 * 经 rule 模块通用快照服务 {@link ReleaseSnapshotService} 以 {@code config_type='data_rule'}
 * 写 {@code rule_release} 跨模块不可变快照（content_hash 由规范序列化计算）。
 * 数据规则无独立版本表：版本历史即 {@code rule_release} 快照（版本号 max+1，唯一索引兜底并发）。
 */
@Service
public class DataRuleReleaseService {

    /** 配置状态（复用 rule 模块 ConfigStatus 字符串值，与 data_rule.status 存储一致） */
    private static final String DRAFT = "DRAFT";
    private static final String FROZEN = "FROZEN";
    private static final String DISABLED = "DISABLED";

    /** 跨模块发布快照的配置类型（rule_release.config_type） */
    public static final String SNAPSHOT_CONFIG_TYPE = "data_rule";

    // 目标必输集/逻辑视图按目标类型取 {@link TargetSpecs}（P4-04 起 A/B 两表共用单源）

    /** 无登录上下文时的操作人缺省值（与 rule 发布快照口径一致） */
    private static final String DEFAULT_OPERATOR = "system";

    private final DataRuleMapper dataRuleMapper;
    private final DataRuleFieldMapper dataRuleFieldMapper;
    private final InterfaceDefMapper interfaceDefMapper;
    private final InterfaceFieldDefMapper interfaceFieldDefMapper;
    private final InterfaceVersionMapper interfaceVersionMapper;
    private final FilterFieldMetaReadService filterFieldMetaReadService;
    private final RuleDependencySnapshotService ruleDependencySnapshotService;
    private final ReleaseSnapshotService releaseSnapshotService;

    public DataRuleReleaseService(DataRuleMapper dataRuleMapper,
                                  DataRuleFieldMapper dataRuleFieldMapper,
                                  InterfaceDefMapper interfaceDefMapper,
                                  InterfaceFieldDefMapper interfaceFieldDefMapper,
                                  InterfaceVersionMapper interfaceVersionMapper,
                                  FilterFieldMetaReadService filterFieldMetaReadService,
                                  RuleDependencySnapshotService ruleDependencySnapshotService,
                                  ReleaseSnapshotService releaseSnapshotService) {
        this.dataRuleMapper = dataRuleMapper;
        this.dataRuleFieldMapper = dataRuleFieldMapper;
        this.interfaceDefMapper = interfaceDefMapper;
        this.interfaceFieldDefMapper = interfaceFieldDefMapper;
        this.interfaceVersionMapper = interfaceVersionMapper;
        this.filterFieldMetaReadService = filterFieldMetaReadService;
        this.ruleDependencySnapshotService = ruleDependencySnapshotService;
        this.releaseSnapshotService = releaseSnapshotService;
    }

    /**
     * 发布：发布前全量校验 → CAS（DRAFT→FROZEN）→ 写 rule_release 快照。
     * 重复发布 409；非 DRAFT 409；校验未通过 422（{@code details.errors}）。
     */
    @Transactional
    public DataRuleVersionResponse publish(Long ruleId, String operator) {
        DataRule rule = requireRule(ruleId);
        if (FROZEN.equals(rule.status())) {
            throw BizException.conflict("ING_DATA_RULE_ALREADY_PUBLISHED",
                    "数据规则已发布，请勿重复发布（修改须先解冻回 DRAFT）：id=" + ruleId);
        }
        if (!DRAFT.equals(rule.status())) {
            throw BizException.conflict("ING_DATA_RULE_NOT_DRAFT",
                    "仅 DRAFT 状态可发布：id=" + ruleId + ", status=" + rule.status());
        }
        String op = normalizeOperator(operator);

        List<DataRuleField> fields = dataRuleFieldMapper.selectByRuleId(ruleId);
        validatePublishable(rule, fields);

        Map<String, Object> content = buildContent(rule, fields);
        Map<String, Object> dependency = buildDependency(rule, fields);

        int rows = dataRuleMapper.updateStatus(ruleId, rule.rowVersion(), DRAFT, FROZEN);
        if (rows == 0) {
            throw BizException.conflict("ING_DATA_RULE_VERSION_CONFLICT",
                    "数据规则已被其他操作更新，请刷新后重试");
        }
        // 跨模块不可变快照（rule_release，config_type='data_rule'）：内容/依赖经 CanonicalJson
        // 单源序列化，content_hash 同源计算；版本号由快照服务 max+1 分配，唯一索引兜底并发
        Long releaseId = releaseSnapshotService.snapshot(SNAPSHOT_CONFIG_TYPE, ruleId,
                content, dependency, op);

        return releaseSnapshotService.listSnapshots(SNAPSHOT_CONFIG_TYPE, ruleId).stream()
                .filter(r -> r.releaseId().equals(releaseId))
                .findFirst()
                .map(DataRuleReleaseService::toResponse)
                .orElseThrow(() -> new IllegalStateException("快照插入后读取失败"));
    }

    /**
     * 解冻：状态 CAS（FROZEN→DRAFT 或 DISABLED→DRAFT，停用规则重新编辑的唯一路径），
     * 原地迁移不新建行；旧内容已由发布快照保留（issue #10 验收项 4）。
     */
    @Transactional
    public void unfreeze(Long ruleId) {
        DataRule rule = requireRule(ruleId);
        String from;
        if (FROZEN.equals(rule.status())) {
            from = FROZEN;
        } else if (DISABLED.equals(rule.status())) {
            from = DISABLED;
        } else {
            throw BizException.conflict("ING_DATA_RULE_NOT_FROZEN",
                    "数据规则未发布或未停用，无需解冻：id=" + ruleId + ", status=" + rule.status());
        }
        int rows = dataRuleMapper.updateStatus(ruleId, rule.rowVersion(), from, DRAFT);
        if (rows == 0) {
            throw BizException.conflict("ING_DATA_RULE_VERSION_CONFLICT",
                    "数据规则已被其他操作更新，请刷新后重试");
        }
    }

    /**
     * 停用：状态 CAS（FROZEN→DISABLED）；停用后不再被执行批次选择（执行侧归 07 票）。
     */
    @Transactional
    public void disable(Long ruleId) {
        DataRule rule = requireRule(ruleId);
        if (!FROZEN.equals(rule.status())) {
            throw BizException.conflict("ING_DATA_RULE_NOT_FROZEN",
                    "仅已发布（FROZEN）数据规则可停用：id=" + ruleId + ", status=" + rule.status());
        }
        int rows = dataRuleMapper.updateStatus(ruleId, rule.rowVersion(), FROZEN, DISABLED);
        if (rows == 0) {
            throw BizException.conflict("ING_DATA_RULE_VERSION_CONFLICT",
                    "数据规则已被其他操作更新，请刷新后重试");
        }
    }

    /**
     * 查询数据规则全部发布快照（version_no 倒序，最新在前）。
     */
    @Transactional(readOnly = true)
    public List<DataRuleVersionResponse> listVersions(Long ruleId) {
        requireRule(ruleId);
        return releaseSnapshotService.listSnapshots(SNAPSHOT_CONFIG_TYPE, ruleId).stream()
                .map(DataRuleReleaseService::toResponse)
                .toList();
    }

    /**
     * 校验预览（issue #10 验收项可选端点）：只校验不落库，不迁移状态，
     * 返回 valid 与完整错误明细（与发布前校验同一规则来源）。
     */
    @Transactional(readOnly = true)
    public DataRuleValidateResponse validate(Long ruleId) {
        DataRule rule = requireRule(ruleId);
        List<DataRuleField> fields = dataRuleFieldMapper.selectByRuleId(ruleId);
        try {
            validatePublishable(rule, fields);
            return new DataRuleValidateResponse(true, List.of());
        } catch (BizException e) {
            List<Map<String, String>> errors = errorsOf(e);
            return new DataRuleValidateResponse(false, errors);
        }
    }

    // ===== 发布前全量校验 =====

    /**
     * 发布前全量校验（issue #10 验收项 2/6）：头必备、绑定接口与筛选门控存在、
     * 字段行逐行完整性（复用 {@link DataRuleService} 单行规则）、目标必输完整性
     * （biz_no/accounting_date/trans_date/amount 须有取值行，参照 #7 UNIQUE_KEY_REQUIRED
     * 完整性思路）、字段级更新旗标联动。不通过以 422 携带 {@code details.errors} 拒绝发布。
     */
    public void validatePublishable(DataRule rule, List<DataRuleField> fields) {
        List<Map<String, String>> errors = new ArrayList<>();

        // 目标类型已注册（TargetSpecs 单源；草稿创建已校验，发布兜底）
        TargetSpecs.TargetSpec spec = TargetSpecs.find(rule.targetType());
        if (spec == null) {
            errors.add(DataRuleService.fieldError(null, "TARGET_TYPE_INVALID",
                    "targetType 未注册目标结构（TargetSpecs）：" + rule.targetType()));
        }

        // 头必备（DB NOT NULL 兜底发布路径）
        if (DataRuleService.isBlank(rule.code())) {
            errors.add(DataRuleService.fieldError(null, "CODE_REQUIRED", "数据规则编码 code 不能为空"));
        }
        if (DataRuleService.isBlank(rule.name())) {
            errors.add(DataRuleService.fieldError(null, "NAME_REQUIRED", "数据规则名称 name 不能为空"));
        }

        // 绑定接口存在（绑定身份创建时已校验，发布兜底）
        if (interfaceDefMapper.selectById(rule.interfaceId()).isEmpty()) {
            errors.add(DataRuleService.fieldError(null, "INTERFACE_NOT_FOUND",
                    "绑定接口不存在：" + rule.interfaceId()));
        }
        // 记录级筛选门控存在（可调内容，发布兜底）
        if (rule.filterGroupId() != null
                && !ruleDependencySnapshotService.filterGroupExists(rule.filterGroupId())) {
            errors.add(DataRuleService.fieldError(null, "FILTER_GROUP_NOT_FOUND",
                    "筛选门控条件组不存在：" + rule.filterGroupId()));
        }

        // 上下文查询缓存：目标字段白名单 / 绑定接口字段定义 / 映射定义
        Map<String, FilterFieldMeta> targetMetas = new TreeMap<>();
        for (FilterFieldMeta meta : filterFieldMetaReadService.listAll()) {
            targetMetas.put(meta.fieldName(), meta);
        }
        Map<String, InterfaceFieldDef> interfaceFields = new TreeMap<>();
        for (InterfaceFieldDef field : interfaceFieldDefMapper.selectByInterfaceId(rule.interfaceId())) {
            interfaceFields.put(field.fieldCode(), field);
        }
        Map<Long, com.fmp.accounting.rule.domain.MappingDef> mappingDefs = new LinkedHashMap<>();

        // 字段行逐行完整性（与草稿行保存共用同一规则来源）
        for (DataRuleField field : fields) {
            DataRuleService.FieldPayload payload = DataRuleService.FieldPayload.of(field);
            FilterFieldMeta targetMeta = targetMetas.get(field.targetField());
            InterfaceFieldDef sourceField = null;
            if ("SOURCE_FIELD".equals(field.sourceType()) && !DataRuleService.isBlank(field.sourceFieldCode())) {
                sourceField = interfaceFields.get(field.sourceFieldCode());
            }
            errors.addAll(DataRuleService.fieldRuleErrors(payload, targetMeta, sourceField));
            errors.addAll(publishContextErrors(rule, payload, targetMeta, sourceField, mappingDefs));
        }

        // 目标必输完整性：该目标类型 NOT NULL 且须经规则/执行层取值的字段须有取值行（TargetSpecs）
        if (spec != null) {
            Set<String> configuredTargets = new LinkedHashSet<>();
            for (DataRuleField field : fields) {
                configuredTargets.add(field.targetField());
            }
            List<String> missing = new ArrayList<>(spec.requiredFields().stream()
                    .sorted()
                    .filter(required -> !configuredTargets.contains(required))
                    .toList());
            if (!missing.isEmpty()) {
                errors.add(DataRuleService.fieldError(null, "TARGET_FIELD_REQUIRED",
                        "目标必输字段缺少取值配置：" + String.join("、", missing)
                                + "（" + rule.targetType() + " 必输字段）"));
            }
        }

        if (!errors.isEmpty()) {
            throw BizException.unprocessable("ING_DATA_RULE_VALIDATE_FAILED",
                    "发布前完整性校验未通过", Map.of("errors", errors));
        }
    }

    /**
     * 发布路径的上下文校验（与 {@link DataRuleService} 保存行校验同口径；
     * 独立成方法以传入预查缓存，避免逐行重复查库）。
     */
    private List<Map<String, String>> publishContextErrors(DataRule rule,
                                                           DataRuleService.FieldPayload payload,
                                                           FilterFieldMeta targetMeta,
                                                           InterfaceFieldDef sourceField,
                                                           Map<Long, com.fmp.accounting.rule.domain.MappingDef> mappingDefs) {
        List<Map<String, String>> errors = new ArrayList<>();
        if (targetMeta == null) {
            errors.add(DataRuleService.fieldError(payload.targetField(), "TARGET_FIELD_NOT_ALLOWED",
                    "目标字段不在 filter_field_meta 白名单（目标暴露字段）：" + payload.targetField()));
        }
        // 目标字段须在该目标类型业务可写面（与草稿保存校验同口径，TargetSpecs 单源）
        TargetSpecs.TargetSpec spec = TargetSpecs.find(rule.targetType());
        if (spec != null && !spec.writableFieldTypes().containsKey(payload.targetField())) {
            errors.add(DataRuleService.fieldError(payload.targetField(), "TARGET_FIELD_NOT_ALLOWED",
                    "目标字段不在该目标类型业务可写面（" + rule.targetType() + "）：" + payload.targetField()));
        }
        if ("SOURCE_FIELD".equals(payload.sourceType()) && sourceField == null
                && !DataRuleService.isBlank(payload.sourceFieldCode())) {
            errors.add(DataRuleService.fieldError(payload.targetField(), "SOURCE_FIELD_NOT_FOUND",
                    "来源字段不存在于绑定接口的字段定义：" + payload.sourceFieldCode()));
        }
        if ("SOURCE_FIELD".equals(payload.sourceType()) && targetMeta != null && sourceField != null
                && !DataRuleService.isTypeCompatible(sourceField.fieldType(), targetMeta.fieldType())) {
            errors.add(DataRuleService.fieldError(payload.targetField(), "SOURCE_TARGET_TYPE_INCOMPATIBLE",
                    "来源/目标类型不相容：" + sourceField.fieldType() + " → " + targetMeta.fieldType()
                            + "（允许同型直传、NUMBER→DECIMAL、CHAR→DECIMAL、CHAR→DATE）"));
        }
        if ("MAPPING".equals(payload.sourceType()) && payload.mappingDefId() != null) {
            var mappingDef = mappingDefs.computeIfAbsent(payload.mappingDefId(),
                    id -> ruleDependencySnapshotService.findMappingDef(id).orElse(null));
            if (mappingDef == null) {
                errors.add(DataRuleService.fieldError(payload.targetField(), "MAPPING_NOT_FOUND",
                        "映射定义不存在：" + payload.mappingDefId()));
            } else if ("DISABLED".equals(mappingDef.status())) {
                errors.add(DataRuleService.fieldError(payload.targetField(), "MAPPING_DISABLED",
                        "映射定义已停用，不可被新配置引用：" + mappingDef.code()));
            }
        }
        if (payload.updateFlag() && !Boolean.TRUE.equals(rule.updateExisting())) {
            errors.add(DataRuleService.fieldError(payload.targetField(), "UPDATE_FLAG_NOT_ALLOWED",
                    "update_flag 仅在规则 update_existing=true 时可配置"));
        }
        return errors;
    }

    // ===== 内容/依赖打包 =====

    /**
     * 数据规则内容快照（发布 content_json）：头 code/name/description/targetType/
     * updateExisting/filterGroupId + fields[]（字段传递行，键序固定自解释），
     * 字段行按显示顺序、目标字段升序（Mapper 查询序，确定可复现）。
     */
    public Map<String, Object> buildContent(DataRule rule, List<DataRuleField> fields) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("code", rule.code());
        content.put("name", rule.name());
        content.put("description", rule.description());
        content.put("targetType", rule.targetType());
        content.put("updateExisting", rule.updateExisting());
        content.put("filterGroupId", rule.filterGroupId());
        List<Map<String, Object>> fieldList = new ArrayList<>();
        for (DataRuleField field : fields) {
            DataRuleService.FieldPayload payload = DataRuleService.FieldPayload.of(field);
            Map<String, Object> fieldMap = new LinkedHashMap<>();
            fieldMap.put("targetField", payload.targetField());
            fieldMap.put("sourceType", payload.sourceType());
            fieldMap.put("sourceFieldCode", payload.sourceFieldCode());
            fieldMap.put("constantValue", payload.constantValue());
            fieldMap.put("mappingDefId", payload.mappingDefId());
            fieldMap.put("symbol", payload.symbol());
            fieldMap.put("updateFlag", payload.updateFlag());
            fieldMap.put("displayOrder", payload.displayOrder());
            fieldList.add(fieldMap);
        }
        content.put("fields", fieldList);
        return content;
    }

    /**
     * 数据规则依赖快照（发布 dependency_json，issue #10 验收项 4「内联筛选、映射、值集及
     * 目标结构依赖版本」）：筛选组完整树（FilterGroup+conditions 递归内联，执行期按快照求值）
     * + 映射定义头行 + 映射行引用的值集（头+值项，版本固定）+ 接口绑定信息
     * （interface_id/interface_code/接口已发布版本号）+ 目标结构说明
     * （filter_field_meta 中目标字段白名单元数据，按字段名升序）。
     */
    public Map<String, Object> buildDependency(DataRule rule, List<DataRuleField> fields) {
        Map<String, Object> dependency = new LinkedHashMap<>();

        // 记录级筛选门控：完整树内联（组不存在时抛 404——发布前校验已兜底存在性）
        dependency.put("filterGroup", rule.filterGroupId() == null ? null
                : ruleDependencySnapshotService.snapshotFilterGroupTree(rule.filterGroupId()));

        // MAPPING 取值行引用的映射定义头行 + 映射行引用的值集（按 id 升序去重，版本固化）
        List<Long> mappingDefIds = fields.stream()
                .filter(field -> "MAPPING".equals(field.sourceType()) && field.mappingDefId() != null)
                .map(DataRuleField::mappingDefId)
                .toList();
        List<Map<String, Object>> mappingDefs =
                ruleDependencySnapshotService.snapshotMappingDefs(mappingDefIds);
        dependency.put("mappingDefs", mappingDefs);

        List<Long> valueSetIds = new ArrayList<>();
        for (Map<String, Object> mappingDef : mappingDefs) {
            Object items = mappingDef.get("items");
            if (items instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> itemMap && itemMap.get("valueSetId") instanceof Long valueSetId) {
                        valueSetIds.add(valueSetId);
                    }
                }
            }
        }
        dependency.put("valueSets", ruleDependencySnapshotService.snapshotValueSets(valueSetIds));

        // 接口绑定信息：绑定身份 + 接口已发布版本号（接口未发布时为 null，执行期按当前发布版本验证）
        Map<String, Object> interfaceBinding = new LinkedHashMap<>();
        interfaceBinding.put("interfaceId", rule.interfaceId());
        interfaceBinding.put("interfaceCode", interfaceDefMapper.selectById(rule.interfaceId())
                .map(InterfaceDef::code).orElse(null));
        Integer publishedVersionNo = interfaceVersionMapper.selectMaxVersionNo(rule.interfaceId());
        interfaceBinding.put("publishedVersionNo", publishedVersionNo);
        dependency.put("interfaceBinding", interfaceBinding);

        // 目标结构说明：filter_field_meta 中目标字段白名单元数据（fieldName/fieldType/description，按字段名升序）
        List<Map<String, Object>> targetFields = new ArrayList<>();
        for (FilterFieldMeta meta : filterFieldMetaReadService.listAll()) {
            Map<String, Object> fieldMap = new LinkedHashMap<>();
            fieldMap.put("fieldName", meta.fieldName());
            fieldMap.put("fieldType", meta.fieldType());
            fieldMap.put("description", meta.description());
            targetFields.add(fieldMap);
        }
        Map<String, Object> targetStructure = new LinkedHashMap<>();
        targetStructure.put("targetType", rule.targetType());
        targetStructure.put("view", TargetSpecs.find(rule.targetType()) == null
                ? null : TargetSpecs.find(rule.targetType()).view());
        targetStructure.put("fields", targetFields);
        dependency.put("targetStructure", targetStructure);

        return dependency;
    }

    // ===== 私有辅助 =====

    private DataRule requireRule(Long id) {
        return dataRuleMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("ING_DATA_RULE_NOT_FOUND",
                        "数据规则不存在：id=" + id));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, String>> errorsOf(BizException e) {
        Object errors = e.getDetails() == null ? null : e.getDetails().get("errors");
        return errors instanceof List ? (List<Map<String, String>>) errors : List.of();
    }

    private static String normalizeOperator(String operator) {
        if (operator == null || operator.isBlank()) {
            return DEFAULT_OPERATOR;
        }
        return operator.trim();
    }

    private static DataRuleVersionResponse toResponse(Release release) {
        return new DataRuleVersionResponse(release.releaseId(), release.configId(), release.versionNo(),
                release.contentJson(), release.contentHash(), release.dependencyJson(),
                release.operator(), release.createdAt());
    }
}
