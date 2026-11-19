package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.service.ValueSetReadService;
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.domain.MappingDef;
import com.fmp.accounting.rule.domain.MappingItem;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
import com.fmp.accounting.rule.infra.MappingDefMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.shared.api.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * 规则依赖快照打包服务（P3-06：供数据引擎发布 data_rule 时内联依赖）。
 *
 * <p>数据规则发布的 {@code dependency_json} 需要内联筛选组完整树、映射定义头行与值集依赖，
 * 这些内容分属 rule 模块表（filter_group/filter_condition/mapping_def/mapping_item）与
 * masterdata 表（value_set/value_set_item）；ingestion 不得直达他方 infra，故由本服务
 * 聚合打包（与 {@link RuleReleaseService} 冻结打包同一数据来源，键序固定自解释，
 * 保证同内容序列化字节一致）。
 *
 * <p>本服务只打包不落库（快照写入归 {@link ReleaseSnapshotService}）；
 * 引用存在性由调用方发布前校验兜底，此处对象不存在一律 404。
 */
@Service
public class RuleDependencySnapshotService {

    private final FilterGroupMapper filterGroupMapper;
    private final FilterConditionMapper filterConditionMapper;
    private final MappingDefMapper mappingDefMapper;
    private final MappingItemMapper mappingItemMapper;
    private final ValueSetReadService valueSetReadService;

    public RuleDependencySnapshotService(FilterGroupMapper filterGroupMapper,
                                         FilterConditionMapper filterConditionMapper,
                                         MappingDefMapper mappingDefMapper,
                                         MappingItemMapper mappingItemMapper,
                                         ValueSetReadService valueSetReadService) {
        this.filterGroupMapper = filterGroupMapper;
        this.filterConditionMapper = filterConditionMapper;
        this.mappingDefMapper = mappingDefMapper;
        this.mappingItemMapper = mappingItemMapper;
        this.valueSetReadService = valueSetReadService;
    }

    /**
     * 打包筛选组完整树（头 + 条件叶子 + 子组递归，AST 全量内联）。
     * 结构与 {@code RuleReleaseService.buildGroupContent} 一致；遇环停止继续递归
     * （结构合法性由 {@link com.fmp.accounting.rule.domain.FilterEvaluator} 求值时校验）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> snapshotFilterGroupTree(Long groupId) {
        FilterGroup root = filterGroupMapper.selectById(groupId)
                .orElseThrow(() -> BizException.notFound("RULE_RELEASE_CONFIG_NOT_FOUND",
                        "条件组不存在：id=" + groupId));
        return buildGroupNode(root, new LinkedHashSet<>());
    }

    /**
     * 打包映射定义头行（头 code/name + 全部映射行），结构与 {@code RuleReleaseService.buildMappingContent}
     * 一致；按传入 ID 顺序返回（不存在抛 404）。
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> snapshotMappingDefs(List<Long> mappingDefIds) {
        List<Map<String, Object>> defs = new ArrayList<>();
        for (Long mappingDefId : new LinkedHashSet<>(mappingDefIds)) {
            MappingDef def = mappingDefMapper.selectById(mappingDefId)
                    .orElseThrow(() -> BizException.notFound("RULE_RELEASE_CONFIG_NOT_FOUND",
                            "映射定义不存在：id=" + mappingDefId));
            Map<String, Object> defMap = new LinkedHashMap<>();
            defMap.put("id", def.id());
            defMap.put("code", def.code());
            defMap.put("name", def.name());

            List<Map<String, Object>> items = new ArrayList<>();
            for (MappingItem item : mappingItemMapper.selectByMappingId(def.id())) {
                Map<String, Object> itemMap = new LinkedHashMap<>();
                itemMap.put("targetField", item.targetField());
                itemMap.put("valueMethod", item.valueMethod());
                itemMap.put("sourceField", item.sourceField());
                itemMap.put("constantValue", item.constantValue());
                itemMap.put("valueSetId", item.valueSetId());
                itemMap.put("symbol", item.symbol());
                itemMap.put("concatOrder", item.concatOrder());
                itemMap.put("displayOrder", item.displayOrder());
                items.add(itemMap);
            }
            defMap.put("items", items);
            defs.add(defMap);
        }
        return defs;
    }

    /**
     * 打包值集依赖（头 + 值项，按值集 ID 升序去重），结构与 {@code RuleReleaseService.buildMappingDependency}
     * 一致，保证映射 VALUESET 取值的依赖版本固化。
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> snapshotValueSets(List<Long> valueSetIds) {
        TreeSet<Long> ids = new TreeSet<>(valueSetIds);
        List<Map<String, Object>> valueSets = new ArrayList<>();
        for (Long valueSetId : ids) {
            valueSetReadService.findById(valueSetId).ifPresent(vs -> {
                Map<String, Object> valueSetMap = new LinkedHashMap<>();
                valueSetMap.put("id", vs.id());
                valueSetMap.put("code", vs.code());
                valueSetMap.put("name", vs.name());
                valueSetMap.put("definitionType", vs.definitionType());
                valueSetMap.put("version", vs.version());
                valueSetMap.put("effectiveFrom", localDateText(vs.effectiveFrom()));
                valueSetMap.put("effectiveTo", localDateText(vs.effectiveTo()));

                List<Map<String, Object>> valueItems = new ArrayList<>();
                for (ValueSetItem item : valueSetReadService.listItems(valueSetId)) {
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
        return valueSets;
    }

    /**
     * 条件组存在性检查（P3-06：数据规则引用 filter_group_id 的保存/发布校验用，只查不打包）。
     */
    @Transactional(readOnly = true)
    public boolean filterGroupExists(Long groupId) {
        return groupId != null && filterGroupMapper.selectById(groupId).isPresent();
    }

    /**
     * 按主键查询映射定义（P3-06：数据规则 MAPPING 取值的存在性与停用状态校验用）。
     */
    @Transactional(readOnly = true)
    public Optional<MappingDef> findMappingDef(Long mappingDefId) {
        if (mappingDefId == null) {
            return Optional.empty();
        }
        return mappingDefMapper.selectById(mappingDefId);
    }

    // ===== 私有辅助 =====

    /** 递归构建条件组节点（头 + 条件叶子 + 子组）；visited 防环 */
    private Map<String, Object> buildGroupNode(FilterGroup group, Set<Long> visited) {
        if (!visited.add(group.id())) {
            // 环引用：跳过已访问节点（结构与 ConfigPreviewService.collectTree 同口径）
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("id", group.id());
            node.put("code", group.code());
            return node;
        }
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("id", group.id());
        content.put("code", group.code());
        content.put("name", group.name());
        content.put("logic", group.logic());

        List<Map<String, Object>> conditions = new ArrayList<>();
        for (FilterCondition condition : filterConditionMapper.selectByGroupId(group.id())) {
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
            subGroups.add(buildGroupNode(child, visited));
        }
        content.put("subGroups", subGroups);
        return content;
    }

    private static String localDateText(LocalDate date) {
        return date == null ? null : date.toString();
    }
}
