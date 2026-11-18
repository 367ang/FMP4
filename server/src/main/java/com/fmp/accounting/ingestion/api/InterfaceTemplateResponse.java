package com.fmp.accounting.ingestion.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 配置模板导出响应（P3-07）：{@code GET /api/v1/interfaces/{id}/template} 返回体。
 *
 * <p>JSON 键 {@code interface} 为接口内容对象（头 + 全部字段行）；
 * {@code contentHash} 对该对象的规范序列化（与发布 content_json 同一构建器与键序，
 * shared/support/CanonicalJson 单源）计算 SHA-256，保证「同内容导出/发布哈希一致、
 * 导入回环可复算」。
 */
@Schema(description = "配置模板（导出）")
public record InterfaceTemplateResponse(
        @Schema(description = "模板格式版本（当前固定 1）", example = "1")
        Integer templateVersion,

        @Schema(description = "接口内容（头 + 全部字段行）")
        @JsonProperty("interface")
        InterfaceTemplateInterface content,

        @Schema(description = "内容哈希：对 interface 内容的规范序列化计算 SHA-256（CanonicalJson 单源）",
                example = "3f1a…（64 位）")
        String contentHash) {

    /** 模板格式版本（当前固定 1；后续结构演进时递增并保留旧版导入兼容判定） */
    public static final int TEMPLATE_VERSION = 1;
}
