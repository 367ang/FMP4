package com.fmp.accounting.ingestion.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 配置模板导入命令（P3-07）：{@code POST /api/v1/interfaces/import} 请求体，
 * 结构与导出模板一致（JSON 键 {@code interface} 为接口内容对象）；
 * 经完整校验后生成新草稿（code 已存在返回 409，不覆盖已发布版本）。
 */
@Schema(description = "配置模板导入命令")
public record InterfaceTemplateImportRequest(
        @Schema(description = "模板格式版本（当前支持 1）", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "templateVersion 不能为空")
        Integer templateVersion,

        @Schema(description = "接口内容（头 + 全部字段行）", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "template 不能为空")
        @Valid
        @JsonProperty("interface")
        InterfaceTemplateInterface content,

        @Schema(description = "导出方内容哈希：与 interface 内容重算值一致，不一致按篡改拒绝（422）",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "contentHash 不能为空")
        String contentHash) {
}
