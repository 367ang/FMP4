package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 科目初始化导入结果（POST /api/v1/subjects/import）。
 *
 * <p>逐行校验并写入，失败行不中断其余行；{@code rows} 按文件行号升序返回全部行明细。
 */
@Schema(description = "科目导入结果")
public record SubjectImportResult(
        @Schema(description = "解析的数据行总数", example = "3") int total,
        @Schema(description = "成功导入行数", example = "2") int successCount,
        @Schema(description = "失败行数", example = "1") int failedCount,
        @Schema(description = "逐行结果明细（按文件行号升序）") List<Row> rows) {

    /**
     * 单行导入结果：{@code success} 为 true 时给出生成的完整编码与主键；
     * 为 false 时给出错误描述（含文件行号，便于行级定位）。
     */
    @Schema(description = "科目导入单行结果")
    public record Row(
            @Schema(description = "文件行号（1 起，含表头与注释行的物理行号）", example = "3") int line,
            @Schema(description = "是否成功", example = "true") boolean success,
            @Schema(description = "生成的完整科目编码（成功时）", example = "100101", nullable = true) String code,
            @Schema(description = "主键（成功时）", example = "11", nullable = true) Long id,
            @Schema(description = "错误描述（失败时）", example = "名称+币种重复：库存现金/CNY", nullable = true) String message) {
    }
}
