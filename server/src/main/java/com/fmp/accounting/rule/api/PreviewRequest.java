package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.util.Map;

/**
 * 样本预览命令（P2-17）。
 *
 * <p>{@code sample} 为一行样本字段值：键为字段名、值为十进制字符串或 ISO 日期字符串
 * （金额红线第 1 条：JSON 中以十进制字符串传输，禁止浮点）；缺字段等价于该字段值为 null。
 */
@Schema(description = "样本预览命令")
public record PreviewRequest(
        @Schema(description = "配置类型：filter_group/mapping_def", example = "filter_group", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "configType 不能为空")
        @Pattern(regexp = "filter_group|mapping_def", message = "configType 须为 filter_group/mapping_def 之一")
        String configType,

        @Schema(description = "配置对象业务主键", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "configId 不能为空")
        Long configId,

        @Schema(description = "样本行字段值（fieldName → 十进制字符串/ISO 日期字符串；缺字段视为 null）",
                example = "{\"amount\":\"150.00\",\"currency\":\"CNY\"}", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "sample 不能为空")
        Map<String, String> sample) {
}
