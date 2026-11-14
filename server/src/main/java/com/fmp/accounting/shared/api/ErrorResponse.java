package com.fmp.accounting.shared.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * 统一错误体（概要设计 §10.1）：所有非 2xx 响应均返回本结构。
 *
 * @param code    错误码，格式 {@code <模块前缀>_<语义>}，如 {@code MD_VALUE_SET_CODE_DUPLICATED}
 * @param message 面向调用方的错误描述（中文）
 * @param details 结构化明细（如字段校验错误、规则路径），无明细时为 {@code null}
 * @param traceId 链路追踪 ID，由 P1-08 日志链路写入 MDC；此处仅读取填充，取不到为 {@code null}
 */
@Schema(description = "统一错误体")
public record ErrorResponse(
        @Schema(description = "错误码", example = "MD_VALUE_SET_CODE_DUPLICATED") String code,
        @Schema(description = "错误描述", example = "值集编码已存在") String message,
        @Schema(description = "结构化明细（字段错误等）", nullable = true) Map<String, Object> details,
        @Schema(description = "链路追踪 ID", nullable = true, example = "7f3a9c2e1b") String traceId) {

    public static ErrorResponse of(String code, String message) {
        return new ErrorResponse(code, message, null, currentTraceId());
    }

    public static ErrorResponse of(String code, String message, Map<String, Object> details) {
        return new ErrorResponse(code, message, details, currentTraceId());
    }

    /**
     * 从日志 MDC 读取 traceId（由 P1-08 日志链路负责生成与写入）；
     * shared 只读取不生成，读取不到返回 {@code null}。
     */
    private static String currentTraceId() {
        return org.slf4j.MDC.get("traceId");
    }
}
