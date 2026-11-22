package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 会计侧配置包导入结果（P4-05BE）：逐对象 IMPORTED/SKIPPED 明细 + 冻结后的事件 ID。
 */
@Schema(description = "会计侧配置包导入结果")
public record AccountingConfigPackageImportResult(
        @Schema(description = "逐对象导入明细")
        List<ObjectResult> objects,

        @Schema(description = "正向事件 ID（事件级冻结后）", example = "1", nullable = true)
        Long positiveEventId,

        @Schema(description = "冲销事件 ID（冻结后）", example = "2", nullable = true)
        Long reverseEventId) {

    @Schema(description = "单对象导入明细")
    public record ObjectResult(
            @Schema(description = "对象类型", example = "accounting_event")
            String objectType,

            @Schema(description = "对象编码", example = "EV-PAY-ORDER-P4")
            String code,

            @Schema(description = "状态：IMPORTED/SKIPPED", example = "IMPORTED")
            String status,

            @Schema(description = "说明", example = "事件级冻结完成（releaseId=1）")
            String message) {
    }
}
