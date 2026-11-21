package com.fmp.accounting.rule.domain;

/**
 * 受限 SQL 静态校验异常（P4-01BE：{@link SqlGuard} 校验不通过时抛出）。
 *
 * <p>message 为可直接展示给配置管理员的原因（中文），service 层捕获后以
 * 422 统一错误体（{@code details.errors}）返回，不改变语义。
 */
public class SqlGuardException extends RuntimeException {

    public SqlGuardException(String message) {
        super(message);
    }
}
