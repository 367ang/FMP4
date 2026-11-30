package com.fmp.accounting.shared.config;

import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.ErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全局异常处理器（概要设计 §10.1）：所有非 2xx 响应统一为
 * {@link ErrorResponse}（{@code code/message/details/traceId}）。
 *
 * <p>{@code traceId} 仅读取日志 MDC（由 P1-08 链路生成写入），读不到则留空。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 业务异常：按携带的错误码与状态返回 */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ErrorResponse> handleBiz(BizException ex) {
        return ResponseEntity.status(ex.getStatus())
                .body(ErrorResponse.of(ex.getCode(), ex.getMessage(), ex.getDetails()));
    }

    /**
     * 参数绑定/校验失败（含 {@code @Validated} 查询参数与 {@code @RequestBody} 校验），
     * 统一 400，字段错误写入结构化 {@code details.fields}。
     */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<ErrorResponse> handleBind(BindException ex) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            fields.put(fieldError.getField(), fieldError.getDefaultMessage());
        }
        return ResponseEntity.badRequest().body(ErrorResponse.of(
                "COMMON_INVALID_ARGUMENT", "请求参数校验失败", Map.of("fields", fields)));
    }

    /**
     * 查询参数类型转换失败（如 {@code Long} 参数传入非数字）：
     * {@link MethodArgumentTypeMismatchException} 原先掉进兜底 500（语义错误——属客户端输入问题），
     * 统一 400 统一错误体，字段名与目标类型写入结构化 {@code details.fields}。
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        String type = ex.getRequiredType() == null ? "未知" : ex.getRequiredType().getSimpleName();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put(String.valueOf(ex.getName()), "须为 " + type + " 类型");
        return ResponseEntity.badRequest().body(ErrorResponse.of(
                "COMMON_INVALID_ARGUMENT", "请求参数类型不匹配", Map.of("fields", fields)));
    }

    /**
     * 查询参数方法级校验失败（P3-W4-09：Controller 类级 {@code @Validated} 下
     * {@code @RequestParam} 上的 {@code @Pattern} 约束经 MethodValidationInterceptor 抛出
     * {@link ConstraintViolationException}，原兜底 500 语义错误），统一 400，
     * 字段错误写入结构化 {@code details.fields}（与 BindException 同款结构）。
     */
    @ExceptionHandler(jakarta.validation.ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraintViolation(
            jakarta.validation.ConstraintViolationException ex) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (jakarta.validation.ConstraintViolation<?> violation : ex.getConstraintViolations()) {
            // propertyPath 形如 listBatches.status：取末段参数名，同类多约束消息以分号聚合
            String path = violation.getPropertyPath().toString();
            String name = path.contains(".") ? path.substring(path.lastIndexOf('.') + 1) : path;
            fields.merge(name, violation.getMessage(), (a, b) -> a + "；" + b);
        }
        return ResponseEntity.badRequest().body(ErrorResponse.of(
                "COMMON_INVALID_ARGUMENT", "请求参数校验失败", Map.of("fields", fields)));
    }

    /** 兜底：未预期异常统一 500，错误细节不外泄（审计红线：敏感信息不出端点） */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        log.error("未预期异常", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ErrorResponse.of("COMMON_INTERNAL_ERROR", "服务内部错误，请携带 traceId 联系运维"));
    }

    /**
     * 鉴权拒绝（P1-03-c）：方法级 {@code @PreAuthorize} 抛出的
     * {@link AuthorizationDeniedException}（其父类 {@link AccessDeniedException}）
     * 统一 403，符合概要设计 §10.1 错误结构与 P1-03-c 双重校验 DoD。
     */
    @ExceptionHandler({AccessDeniedException.class, AuthorizationDeniedException.class})
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ErrorResponse.of("FORBIDDEN", "无权限访问该资源"));
    }
}
