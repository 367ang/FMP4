package com.fmp.accounting.audit.api;

import com.fmp.accounting.audit.domain.AuditAction;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 审计注解：标注在写操作上，由 {@code AuditedAspect} 在执行后自动写 audit_log。
 *
 * <p>用法示例：
 * <pre>{@code
 * @Audited(action = AuditAction.UPDATE, objectType = "subject")
 * public Subject updateSubject(UpdateSubjectCommand cmd) { ... }
 * }</pre>
 *
 * <p>切面取数约定：SpEL 表达式求值。{@link #objectId()}、{@link #beforeValue()}、
 * {@link #afterValue()} 支持 SpEL，{@code #root.args} / {@code #result} 可用；
 * 未提供表达式时按方法参数/返回值的 JSON 序列化兜底。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Audited {

    /** 动作（六类之一） */
    AuditAction action();

    /** 对象类型（如 "subject"、"voucher"） */
    String objectType();

    /** 对象 ID SpEL，如 {@code "#cmd.id"}；缺省取 {@code #result.id} 或首个参数 */
    String objectId() default "";

    /** 操作者 SpEL，如 {@code "#cmd.operator"}；缺省取 SecurityContext 当前用户 */
    String operator() default "";

    /** 前值 JSON SpEL；缺省为 {@code null} */
    String beforeValue() default "";

    /** 后值 JSON SpEL；缺省序列化 {@code #result} */
    String afterValue() default "";

    /** 请求 ID SpEL；缺省取当前请求 traceId */
    String requestId() default "";

    /** 批次 ID SpEL */
    String batchId() default "";
}
