package com.fmp.accounting.rule.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 映射执行纯函数（P3-07 / issue #11：数据规则 MAPPING 取值的唯一执行实现）。
 *
 * <p>解析语义与 {@link ConfigPreviewService} 映射预览共用（本类为单源实现，预览经它计算）：
 * <ul>
 *   <li>SOURCE：取来源字段值（行数据缺失时记 {@code SOURCE_FIELD_MISSING}，目标值为 null）；</li>
 *   <li>CONSTANT：直接使用常数值；</li>
 *   <li>VALUESET：按来源字段值（缺省用目标字段名，兼容既有数据）匹配 {@code item_code}
 *       返回 {@code item_label}，未命中记 {@code VALUE_SET_ITEM_NOT_MATCHED}；</li>
 *   <li>CONCAT：按片段顺序拼接来源字段值与常数（来源缺失时常数仍照常拼接，确定性：不因缺失中断整行计算）。</li>
 * </ul>
 *
 * <p>纯函数、无框架与持久化依赖：映射行与值集项均由调用方以快照传入
 * （执行期来自数据规则发布 {@code dependency_json}，预览期来自当前配置行），
 * 运行时不回查映射定义或值集草稿表（账务红线第 4 条）。金额/数值不做浮点运算，
 * 拼接按字符串（账务红线第 1 条）；映射输出统一为字符串，按目标字段类型的二次转换
 * 由调用方（数据规则执行层）完成。
 */
public final class MappingExecutor {

    private MappingExecutor() {
    }

    /**
     * 映射行快照（发布 {@code dependency_json.mappingDefs[].items[]} 还原，或映射定义行转换）。
     *
     * @param targetField   目标字段名（映射输出键）
     * @param valueMethod   取值方式：SOURCE/CONSTANT/VALUESET/CONCAT
     * @param sourceField   来源字段名（SOURCE/CONCAT 使用；VALUESET 可选指定查找字段，缺省用目标字段名）
     * @param constantValue 常数值（CONSTANT 使用；CONCAT 拼接尾部常数）
     * @param valueSetId    值集 ID（VALUESET 使用，经 {@code valueSetItemLabels} 解析）
     * @param concatOrder   拼接顺序（CONCAT 声明属性，本期执行按行序遍历，不参与排序）
     */
    public record MappingItemSnapshot(
            String targetField,
            String valueMethod,
            String sourceField,
            String constantValue,
            Long valueSetId,
            Integer concatOrder) {
    }

    /**
     * 映射执行错误明细（targetField + rule + message，定位到具体映射行）。
     *
     * @param targetField 目标字段名
     * @param rule        规则码（{@code SOURCE_FIELD_MISSING} / {@code VALUE_SET_ITEM_NOT_MATCHED} /
     *                    {@code VALUE_METHOD_INVALID}）
     * @param message     面向调用方的错误描述（中文）
     */
    public record MappingError(String targetField, String rule, String message) {
    }

    /**
     * 映射执行结果：目标字段计算值（errors 命中的字段值为 null）+ 错误明细。
     * 调用方约定：errors 非空即视为该次映射执行失败（数据规则 MAPPING 取值未命中按执行失败处理）。
     */
    public record MappingResult(Map<String, String> values, List<MappingError> errors) {

        /** 是否存在执行错误（未命中/缺失来源/取值方式非法） */
        public boolean hasErrors() {
            return !errors.isEmpty();
        }
    }

    /**
     * 按映射行快照逐目标字段计算取值。
     *
     * @param items              映射行快照（按执行顺序；快照打包已按显示顺序、主键升序）
     * @param row                一行字段值（fieldName → 值；缺字段视为 null）
     * @param valueSetItemLabels 值集快照解析表（valueSetId → itemCode → itemLabel，由调用方预先从快照构建）
     * @return 目标字段计算值与错误明细（每个映射行都会出现在 values 中，计算失败的字段值为 null）
     */
    public static MappingResult execute(List<MappingItemSnapshot> items,
                                        Map<String, ?> row,
                                        Map<Long, Map<String, String>> valueSetItemLabels) {
        Map<String, String> targetFields = new LinkedHashMap<>();
        List<MappingError> errors = new ArrayList<>();
        for (MappingItemSnapshot item : items) {
            String target = item.targetField();
            switch (item.valueMethod()) {
                case "SOURCE" -> source(item, target, row, targetFields, errors);
                case "CONSTANT" -> targetFields.put(target, item.constantValue());
                case "VALUESET" -> valueSet(item, target, row, valueSetItemLabels, targetFields, errors);
                case "CONCAT" -> concat(item, target, row, targetFields, errors);
                default -> {
                    // 取值方式非法时保存路径/发布校验已拦截；执行防御性给出错误明细，不中断其余行
                    errors.add(new MappingError(target, "VALUE_METHOD_INVALID",
                            "取值方式不受支持：" + item.valueMethod()));
                    targetFields.put(target, null);
                }
            }
        }
        return new MappingResult(targetFields, errors);
    }

    /** SOURCE：取来源字段值；缺失时目标值为 null 并记缺失来源明细 */
    private static void source(MappingItemSnapshot item, String target, Map<String, ?> row,
                               Map<String, String> targetFields, List<MappingError> errors) {
        Object value = item.sourceField() == null ? null : row.get(item.sourceField());
        if (value == null) {
            errors.add(new MappingError(target, "SOURCE_FIELD_MISSING",
                    "行数据缺少来源字段：" + item.sourceField()));
            targetFields.put(target, null);
        } else {
            targetFields.put(target, textOf(value));
        }
    }

    /** VALUESET：按来源字段值（缺省用目标字段名）匹配 item_code 返回 item_label；未命中记明细 */
    private static void valueSet(MappingItemSnapshot item, String target, Map<String, ?> row,
                                 Map<Long, Map<String, String>> valueSetItemLabels,
                                 Map<String, String> targetFields, List<MappingError> errors) {
        String lookupField = item.sourceField() != null ? item.sourceField() : target;
        Object lookup = row.get(lookupField);
        if (lookup == null) {
            errors.add(new MappingError(target, "SOURCE_FIELD_MISSING",
                    "行数据缺少来源字段：" + lookupField));
            targetFields.put(target, null);
            return;
        }
        Map<String, String> labels = valueSetItemLabels == null ? null : valueSetItemLabels.get(item.valueSetId());
        String label = labels == null ? null : labels.get(textOf(lookup));
        if (label == null) {
            errors.add(new MappingError(target, "VALUE_SET_ITEM_NOT_MATCHED",
                    "值集未匹配 item_code：" + lookup + "（valueSetId=" + item.valueSetId() + "）"));
            targetFields.put(target, null);
        } else {
            targetFields.put(target, label);
        }
    }

    /** CONCAT：按片段顺序拼接来源字段值与常数（字符串拼接，不参与数值运算）；来源缺失常数仍照常拼接 */
    private static void concat(MappingItemSnapshot item, String target, Map<String, ?> row,
                               Map<String, String> targetFields, List<MappingError> errors) {
        StringBuilder builder = new StringBuilder();
        boolean missing = false;
        if (item.sourceField() != null) {
            Object value = row.get(item.sourceField());
            if (value == null) {
                missing = true;
                errors.add(new MappingError(target, "SOURCE_FIELD_MISSING",
                        "行数据缺少来源字段：" + item.sourceField()));
            } else {
                builder.append(textOf(value));
            }
        }
        if (item.constantValue() != null) {
            builder.append(item.constantValue());
        }
        targetFields.put(target, missing && builder.isEmpty() ? null : builder.toString());
    }

    /** 行值文本化（数值/布尔取字符串形式，禁浮点参与计算——拼接与查找仅按字符串语义） */
    private static String textOf(Object value) {
        return value instanceof String s ? s : String.valueOf(value);
    }
}
