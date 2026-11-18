package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 配置模板接口头（P3-07）：导出/导入共用的头 + 全部字段行结构。
 * {@code contentHash} 对本对象（头 + fields）的规范序列化计算（CanonicalJson 单源）；
 * 字段行完整性/业务唯一键/值集引用由导入的发布级校验兜底（空 fields 亦走 422 明细）。
 */
@Schema(description = "配置模板接口内容（头 + 全部字段行）")
public record InterfaceTemplateInterface(
        @Schema(description = "接口编码（全局唯一，导入冲突返回 409 不覆盖）", example = "PAY_ORDER", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Size(max = 64, message = "code 最长 64")
        String code,

        @Schema(description = "接口名称", example = "付款单接口", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "描述", nullable = true)
        @Size(max = 512, message = "description 最长 512")
        String description,

        @Schema(description = "全部字段行", requiredMode = Schema.RequiredMode.REQUIRED)
        @Valid
        List<InterfaceTemplateField> fields) {
}
