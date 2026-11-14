package com.fmp.accounting.rule.domain;

/**
 * 条件 AST 求值异常：字段类型未知、条件值无法解析为字段类型、操作符与类型不匹配、结构非法等。
 *
 * <p>错误码沿用 {@code RULE_FILTER_EVAL_*} 前缀，与统一错误体约定一致；
 * 应用服务可将其映射为 {@code BizException} 返回调用方（P2-11 仅纯函数求值，不落 API）。
 */
public class FilterEvaluationException extends RuntimeException {

    private final String code;

    public FilterEvaluationException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
