package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.service.MappingExecutor;

import java.util.List;
import java.util.Map;

/**
 * 数据规则执行快照（P3-07 / issue #11）：同步批启动时按接口查全部 FROZEN 数据规则，
 * 每条取其 {@code rule_release}（config_type='data_rule'）最新版本的 content_json +
 * dependency_json 还原而成，批内一次读取、全程固定——运行时不回查
 * data_rule_field / mapping_def / filter_group 草稿表（账务红线第 4 条）。
 *
 * <p>记录级插入/更新方式（{@code updateExisting}）、目标类型与字段传递行均以快照为准
 * （头表草稿可被解冻修改，不影响已发布版本的可执行材料）。
 *
 * @param ruleId            数据规则 ID（rule_release.config_id，追溯用）
 * @param releaseId         本次执行使用的发布快照 ID（rule_release.release_id，P3-08 起随快照
 *                          固化：target_record_history.rule_release_id 记录实际执行版本）
 * @param code              数据规则编码（快照 content_json，错误定位用）
 * @param targetType        目标业务类型（快照 content_json，值域见 {@code TargetSpecs} 注册）
 * @param updateExisting    记录级插入/更新方式（快照 content_json）
 * @param filterRoot        记录级筛选门控根组（dependency_json.filterGroup 还原；未配置为 null）
 * @param filterGroups      条件组树全部节点（含根；子组 parentGroupId 已按树关系回填）
 * @param filterConditions  条件组树全部叶子条件
 * @param fields            字段传递行（content_json.fields[] 还原，快照序）
 * @param valueSetItemLabels 值集快照解析表（valueSetId → itemCode → itemLabel，
 *                           dependency_json.valueSets[] 还原，MAPPING VALUESET 取值用）
 */
public record DataRuleSnapshot(
        Long ruleId,
        Long releaseId,
        String code,
        String targetType,
        boolean updateExisting,
        FilterGroup filterRoot,
        List<FilterGroup> filterGroups,
        List<FilterCondition> filterConditions,
        List<FieldRule> fields,
        Map<Long, Map<String, String>> valueSetItemLabels) {

    /**
     * 字段传递行（content_json.fields[] 还原）。
     *
     * @param targetField      目标字段（v_tgt_pay_order 业务可写面，执行层白名单校验）
     * @param sourceType       取值方式：SOURCE_FIELD/CONSTANT/MAPPING
     * @param sourceFieldCode  来源字段编码（SOURCE_FIELD 使用，从行/头合并值取值）
     * @param constantValue    常数值（CONSTANT 使用）
     * @param symbol           金额符号（DECIMAL 目标 '-1' 取相反数）
     * @param updateFlag       字段级更新旗标（update_existing=true 时参与目标更新）
     * @param mappingItems     MAPPING 行引用的映射定义行快照（dependency_json.mappingDefs[] 还原）
     * @param mappingDefCode   引用的映射定义编码（错误定位；非 MAPPING 为 null）
     */
    public record FieldRule(
            String targetField,
            String sourceType,
            String sourceFieldCode,
            String constantValue,
            String symbol,
            boolean updateFlag,
            List<MappingExecutor.MappingItemSnapshot> mappingItems,
            String mappingDefCode) {
    }
}
