package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 配置包导入结果（P3-11 验收 4：可重复导入且不覆盖已发布版本——重复导入全 SKIPPED）。
 *
 * @param objects 逐对象导入摘要（IMPORTED 导入并发布 / SKIPPED 编码已存在跳过不覆盖）
 */
@Schema(description = "配置包导入结果")
public record ConfigPackageImportResult(

        @Schema(description = "逐对象导入摘要")
        List<ObjectResult> objects) {

    /** 导入状态 */
    public static final String STATUS_IMPORTED = "IMPORTED";
    public static final String STATUS_SKIPPED = "SKIPPED";

    @Schema(description = "单对象导入摘要")
    public record ObjectResult(

            @Schema(description = "对象类型：interface_def / data_rule", example = "interface_def")
            String objectType,

            @Schema(description = "对象编码", example = "PAY_ORDER")
            String code,

            @Schema(description = "导入状态：IMPORTED（导入并自动发布）/ SKIPPED（编码已存在，跳过不覆盖）",
                    example = "IMPORTED")
            String status,

            @Schema(description = "摘要说明（发布版本、跳过原因等）",
                    example = "已导入并发布 v1（contentHash 校验通过）")
            String message) {
    }
}
