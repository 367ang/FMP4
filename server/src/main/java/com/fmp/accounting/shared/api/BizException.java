package com.fmp.accounting.shared.api;

import org.springframework.http.HttpStatus;

import java.util.Map;

/**
 * 业务异常：携带错误码与 HTTP 状态，由全局异常处理器转换为统一错误体。
 *
 * <p>错误码约定 {@code <模块前缀>_<语义>}（如 {@code MD_VALUE_SET_NOT_FOUND}），
 * 随错误码登记表同步维护。
 */
public class BizException extends RuntimeException {

    private final String code;
    private final HttpStatus status;
    private final transient Map<String, Object> details;

    private BizException(String code, HttpStatus status, String message, Map<String, Object> details) {
        super(message);
        this.code = code;
        this.status = status;
        this.details = details;
    }

    public static BizException badRequest(String code, String message) {
        return new BizException(code, HttpStatus.BAD_REQUEST, message, null);
    }

    public static BizException notFound(String code, String message) {
        return new BizException(code, HttpStatus.NOT_FOUND, message, null);
    }

    /** 乐观锁/version 冲突、唯一约束冲突等业务冲突，统一 409（概要设计 §10.1） */
    public static BizException conflict(String code, String message) {
        return new BizException(code, HttpStatus.CONFLICT, message, null);
    }

    public static BizException unprocessable(String code, String message, Map<String, Object> details) {
        return new BizException(code, HttpStatus.UNPROCESSABLE_ENTITY, message, details);
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public Map<String, Object> getDetails() {
        return details;
    }
}
