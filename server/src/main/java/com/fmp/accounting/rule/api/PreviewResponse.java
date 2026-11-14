package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * 样本预览结果（P2-17）。
 *
 * <p>按配置类型返回对应区段（另一区段为 {@code null}）：
 * <ul>
 *   <li>filter_group：{@code matched}（是否命中）+ {@code path}（命中路径摘要）+ {@code details}（逐条件结果）；</li>
 *   <li>mapping_def：{@code targetFields}（targetField → 计算值）+ {@code errors}（缺失来源/值集未匹配明细）。</li>
 * </ul>
 * 金额/数值不做浮点运算：拼接按字符串、比较用 BigDecimal（账务红线第 1/8 条）。
 */
@Schema(description = "样本预览结果")
public record PreviewResponse(
        @Schema(description = "条件组预览：样本是否命中", example = "true", nullable = true) Boolean matched,
        @Schema(description = "条件组预览：命中路径摘要（逐条件「命中/未命中」描述，以「；」连接）",
                example = "condition[field=amount][GE] 命中；condition[field=currency][EQ] 未命中", nullable = true)
        String path,
        @Schema(description = "条件组预览：逐条件结果明细（mapping_def 预览时为 null）", nullable = true)
        List<FilterConditionPreview> details,
        @Schema(description = "映射预览：目标字段计算值（filter_group 预览时为 null）", nullable = true)
        Map<String, String> targetFields,
        @Schema(description = "映射预览：缺失来源/值集未匹配明细（filter_group 预览时为 null）", nullable = true)
        List<MappingPreviewError> errors) {

    public static PreviewResponse forFilterGroup(boolean matched, String path,
                                                 List<FilterConditionPreview> details) {
        return new PreviewResponse(matched, path, details, null, null);
    }

    public static PreviewResponse forMappingDef(Map<String, String> targetFields,
                                                List<MappingPreviewError> errors) {
        return new PreviewResponse(null, null, null, targetFields, errors);
    }
}
