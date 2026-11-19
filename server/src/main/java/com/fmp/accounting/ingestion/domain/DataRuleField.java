package com.fmp.accounting.ingestion.domain;

import java.time.OffsetDateTime;

/**
 * 数据规则字段传递行领域模型（对应表 {@code data_rule_field}，属主：ingestion）。
 *
 * <p>声明「目标字段 ← 取值」一行：{@code sourceType} 三值 SOURCE_FIELD（来源字段，取绑定接口
 * {@code interface_field_def.fieldCode}）/ CONSTANT（常数，执行期按目标类型解析）/
 * MAPPING（映射定义，软引用 rule.mapping_def）；{@code symbol} 金额符号仅目标字段为
 * DECIMAL 类型时可配 '-1'（取相反数，红冲场景）；{@code updateFlag} 字段级更新旗标
 * 仅规则头 {@code updateExisting=TRUE} 时有意义。
 */
public record DataRuleField(
        Long id,
        Long dataRuleId,
        String targetField,
        String sourceType,
        String sourceFieldCode,
        String constantValue,
        Long mappingDefId,
        String symbol,
        Boolean updateFlag,
        Integer displayOrder,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
