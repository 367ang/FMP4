package com.fmp.accounting.reporting.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * 事件级冻结快照的最小读取器（工单 12 + 13，ADR-0008）：reporting 不依赖 rule/accounting，
 * 自带只解析对账所需键的小型解析器——从 rule_release 的 content_json/dependency_json 文本取
 * 「金额凭证字段的规则行」与事件来源（targetType/baseView）；工单 13 增跳 A 侧：数据规则快照
 * （{@code config_type='data_rule'}，content_json.fields[]）中金额/币种目标列的来源行。
 *
 * <p>键结构（03BE 定稿格式，与 rule 模块冻结快照对齐，仅按需取键）：
 * <ul>
 *   <li>content_json（会计事件）：{@code classes[].rules[].fields[]}，取值行键
 *       {@code voucherFieldCode/valueMethod/sourceField/constantValue/symbol/concatOrder}；</li>
 *   <li>dependency_json（会计事件）：{@code eventSource{targetType,baseView}} 与
 *       {@code voucherTemplates[{id, fields[{field_code,field_type,summary_method,display_order}]}]}；</li>
 *   <li>content_json（数据规则，跳 A）：{@code fields[]}，取值行键
 *       {@code targetField/sourceType/sourceFieldCode/constantValue/symbol}（同一 targetField 唯一）。</li>
 * </ul>
 *
 * <p>金额凭证字段判定（ADR-0008）：模板中 {@code summary_method='SUM'} 且
 * {@code field_type ∈ {DECIMAL,NUMBER}} 的字段里 {@code display_order} 最小者即分录金额来源，
 * 其在各规则中的取值行给出 {@code sourceField}（= 目标表列）与 {@code symbol}。
 * 跳 A 期望（ADR-0008）= {@code line_values[sourceFieldCode] × symbol}（或常量）对目标表列。
 */
public class ReconciliationSnapshotReader {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private ReconciliationSnapshotReader() {
    }

    /**
     * 按凭证字段的规则取值行（跳 B 求值依据）。
     *
     * @param voucherFieldCode 凭证字段编码（金额字段）
     */
    public record FieldRule(String valueMethod, String sourceField, String constantValue,
                            String symbol, int concatOrder) {
    }

    /** 解析结果：来源（targetType/baseView）+ 金额字段编码及其各规则取值行 */
    public record Snapshot(String targetType, String baseView, String amountFieldCode,
                           List<FieldRule> amountFieldRules) {
    }

    /**
     * 解析事件级快照文本，只取跳 B 所需键；金额字段无规则行时 amountFieldRules 为空
     * （该凭证无法沿配置比对）。
     */
    public static Snapshot parse(String contentJson, String dependencyJson) {
        try {
            JsonNode content = JSON.readTree(contentJson);
            JsonNode dependency = dependencyJson == null || dependencyJson.isBlank()
                    ? JSON.nullNode() : JSON.readTree(dependencyJson);

            String amountFieldCode = resolveAmountFieldCode(dependency);
            List<FieldRule> rules = new ArrayList<>();
            if (amountFieldCode != null) {
                JsonNode classes = content.get("classes");
                if (classes != null && classes.isArray()) {
                    for (JsonNode classNode : classes) {
                        JsonNode rulesNode = classNode.get("rules");
                        if (rulesNode == null || !rulesNode.isArray()) {
                            continue;
                        }
                        for (JsonNode ruleNode : rulesNode) {
                            JsonNode fields = ruleNode.get("fields");
                            if (fields == null || !fields.isArray()) {
                                continue;
                            }
                            for (JsonNode field : fields) {
                                if (amountFieldCode.equals(field.path("voucherFieldCode").asText(null))) {
                                    rules.add(new FieldRule(
                                            field.path("valueMethod").asText(null),
                                            field.path("sourceField").asText(null),
                                            field.path("constantValue").asText(null),
                                            field.path("symbol").asText(null),
                                            field.path("concatOrder").asInt(0)));
                                }
                            }
                        }
                    }
                }
            }
            JsonNode source = dependency.path("eventSource");
            return new Snapshot(
                    source.path("targetType").asText(null),
                    source.path("baseView").asText(null),
                    amountFieldCode,
                    List.copyOf(rules));
        } catch (Exception e) {
            throw new IllegalStateException("对账快照解析失败", e);
        }
    }

    /**
     * 数据规则快照的字段取值行（跳 A 求值依据，工单 13）。
     *
     * @param targetField     目标字段编码（= 目标表列）
     * @param sourceType      取值方式：SOURCE_FIELD/CONSTANT/MAPPING
     * @param sourceFieldCode 来源接口字段编码（SOURCE_FIELD 使用；= line_values 的键）
     * @param constantValue   常数值（CONSTANT 使用）
     * @param symbol          金额符号（±1；DECIMAL 目标 '-1' 取相反数）
     */
    public record DataRuleFieldRule(String targetField, String sourceType,
                                    String sourceFieldCode, String constantValue, String symbol) {
    }

    /**
     * 解析数据规则快照文本（{@code rule_release.config_type='data_rule'} 的 content_json，
     * 工单 13 跳 A）：取 {@code fields[]} 行的 targetField/sourceType/sourceFieldCode/
     * constantValue/symbol（同一 targetField 快照内唯一——一次插入一行）。
     */
    public static List<DataRuleFieldRule> parseDataRuleFields(String contentJson) {
        try {
            JsonNode content = JSON.readTree(contentJson);
            JsonNode fields = content.get("fields");
            if (fields == null || !fields.isArray()) {
                return List.of();
            }
            List<DataRuleFieldRule> rules = new ArrayList<>();
            for (JsonNode field : fields) {
                rules.add(new DataRuleFieldRule(
                        field.path("targetField").asText(null),
                        field.path("sourceType").asText(null),
                        field.path("sourceFieldCode").asText(null),
                        field.path("constantValue").asText(null),
                        field.path("symbol").asText(null)));
            }
            return List.copyOf(rules);
        } catch (Exception e) {
            throw new IllegalStateException("数据规则快照解析失败", e);
        }
    }

    /**
     * 金额凭证字段：模板中 SUM 数值字段里 display_order 最小者（ADR-0008）；
     * 多模板时取全局最小（一期单事件单分类单模板，多分类属罕见形态，仍按同一口径取最小）。
     */
    private static String resolveAmountFieldCode(JsonNode dependency) {
        String bestCode = null;
        int bestOrder = Integer.MAX_VALUE;
        JsonNode templates = dependency.get("voucherTemplates");
        if (templates == null || !templates.isArray()) {
            return null;
        }
        for (JsonNode template : templates) {
            JsonNode fields = template.get("fields");
            if (fields == null || !fields.isArray()) {
                continue;
            }
            for (JsonNode field : fields) {
                boolean sumNumeric = "SUM".equals(field.path("summary_method").asText(null))
                        && ("DECIMAL".equals(field.path("field_type").asText(null))
                            || "NUMBER".equals(field.path("field_type").asText(null)));
                if (!sumNumeric) {
                    continue;
                }
                int order = field.path("display_order").asInt(Integer.MAX_VALUE);
                if (order < bestOrder) {
                    bestOrder = order;
                    bestCode = field.path("field_code").asText(null);
                }
            }
        }
        return bestCode;
    }
}
