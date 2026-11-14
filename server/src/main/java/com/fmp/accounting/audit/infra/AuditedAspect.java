package com.fmp.accounting.audit.infra;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.audit.api.Audited;
import com.fmp.accounting.audit.domain.AuditAction;
import com.fmp.accounting.audit.service.AuditService;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 审计切面：拦截 {@link Audited} 注解的写方法，执行后自动写 audit_log。
 *
 * <p>事务取舍：
 * <ul>
 *   <li>成功路径：与业务方法<strong>同事务</strong>（{@code REQUIRED}），
 *       业务提交则留痕、业务回滚则不留痕——保证留痕与业务事实严格一致。</li>
 *   <li>失败路径：业务方法抛异常后，切面在<strong>独立事务</strong>（{@code REQUIRES_NEW}）
 *       追加 result=FAIL 的留痕，避免业务回滚带走失败日志；随后原异常继续上抛。</li>
 * </ul>
 *
 * <p>敏感凭据在 {@code AuditService} 写入前统一掩码。
 */
@Aspect
@Component
public class AuditedAspect {

    private static final Logger log = LoggerFactory.getLogger(AuditedAspect.class);

    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final ExpressionParser parser = new SpelExpressionParser();
    private final DefaultParameterNameDiscoverer nameDiscoverer = new DefaultParameterNameDiscoverer();
    private final Map<String, Expression> expressionCache = new ConcurrentHashMap<>();

    public AuditedAspect(AuditService auditService, ObjectMapper objectMapper) {
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Around("@annotation(audited)")
    public Object around(ProceedingJoinPoint pjp, Audited audited) throws Throwable {
        MethodSignature signature = (MethodSignature) pjp.getSignature();
        Method method = signature.getMethod();
        EvaluationContext ctx = buildContext(method, pjp.getArgs());

        // 先求值不依赖 #result 的字段（operator/beforeValue/requestId/batchId/objectId 可选）
        String operator = evalStringQuiet(audited.operator(), ctx, "anonymous");
        String beforeValue = evalJsonQuiet(audited.beforeValue(), ctx);
        String requestId = evalStringQuiet(audited.requestId(), ctx, currentTraceId());
        String batchId = evalStringQuiet(audited.batchId(), ctx, null);
        // objectId 若含 #result 则推迟到 proceed 后
        String objectId = evalStringQuiet(audited.objectId(), ctx, null);

        try {
            Object result = pjp.proceed();
            ((StandardEvaluationContext) ctx).setVariable("result", result);

            // #result 就位后再求值依赖它的字段
            if (objectId == null || audited.objectId().contains("#result")) {
                objectId = evalStringQuiet(audited.objectId(), ctx, null);
            }
            if (objectId == null) {
                objectId = resolveObjectIdFromResult(result);
            }
            String afterValue = StringUtils.hasText(audited.afterValue())
                    ? evalJsonQuiet(audited.afterValue(), ctx)
                    : toJson(result);

            auditService.append(operator, audited.action(), audited.objectType(),
                    nullToEmpty(objectId), beforeValue, afterValue, requestId, batchId);
            return result;
        } catch (Throwable ex) {
            // 失败留痕走独立事务，业务回滚仍保留失败记录
            try {
                auditService.appendFailure(operator, audited.action(), audited.objectType(),
                        nullToEmpty(objectId), beforeValue, null, requestId, batchId,
                        truncate(ex.getMessage(), 1000));
            } catch (Exception auditEx) {
                // 审计失败不阻断业务异常上抛，但要落应用日志
                log.error("审计失败留痕写入失败 action={} objectType={}", audited.action(),
                        audited.objectType(), auditEx);
            }
            throw ex;
        }
    }

    private EvaluationContext buildContext(Method method, Object[] args) {
        StandardEvaluationContext ctx = new StandardEvaluationContext();
        String[] names = nameDiscoverer.getParameterNames(method);
        for (int i = 0; i < args.length; i++) {
            String name = (names != null && i < names.length) ? names[i] : "arg" + i;
            ctx.setVariable(name, args[i]);
        }
        ctx.setVariable("args", args);
        return ctx;
    }

    /**
     * 容错版 SpEL 求值：#result 未就位等场景返回 defaultValue，不抛异常。
     */
    private String evalStringQuiet(String spel, EvaluationContext ctx, String defaultValue) {
        if (!StringUtils.hasText(spel)) {
            return defaultValue;
        }
        try {
            Object v = expression(spel).getValue(ctx);
            return v == null ? defaultValue : String.valueOf(v);
        } catch (Exception e) {
            return defaultValue;
        }
    }

    private String evalJsonQuiet(String spel, EvaluationContext ctx) {
        if (!StringUtils.hasText(spel)) {
            return null;
        }
        try {
            Object v = expression(spel).getValue(ctx);
            return toJson(v);
        } catch (Exception e) {
            return null;
        }
    }

    private Expression expression(String spel) {
        return expressionCache.computeIfAbsent(spel, parser::parseExpression);
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            // 始终走 Jackson 序列化：String 会被包装为 JSON 字符串字面量（"..."），
            // 保证写入 JSONB 列时是合法 JSON。
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("审计前后值 JSON 序列化失败，降级为 JSON 字符串字面量: {}", e.getMessage());
            try {
                return objectMapper.writeValueAsString(String.valueOf(value));
            } catch (Exception e2) {
                return null;
            }
        }
    }

    private String resolveObjectIdFromResult(Object result) {
        if (result == null) {
            return "";
        }
        try {
            // getMethod("id") 同时覆盖 POJO getter 与 record 访问器
            Object id = result.getClass().getMethod("id").invoke(result);
            return id == null ? "" : String.valueOf(id);
        } catch (Exception e) {
            return "";
        }
    }

    private String currentTraceId() {
        return MDC.get("traceId");
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
