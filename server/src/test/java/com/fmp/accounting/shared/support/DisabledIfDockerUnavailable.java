package com.fmp.accounting.shared.support;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Docker 不可用（本机无 docker，Testcontainers 无法起真实容器）时跳过测试。
 *
 * <p>CI 环境（有 docker）执行 Testcontainers 集成测试；本机用 {@link TestTags#LOCAL}
 * 直连真实中间件的测试替代验证。
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ExtendWith(DisabledIfDockerUnavailable.DockerCondition.class)
public @interface DisabledIfDockerUnavailable {

    class DockerCondition implements ExecutionCondition {
        @Override
        public ConditionEvaluationResult evaluateExecutionCondition(
                org.junit.jupiter.api.extension.ExtensionContext context) {
            if (isDockerAvailable()) {
                return ConditionEvaluationResult.enabled("Docker 可用，执行 Testcontainers 测试");
            }
            return ConditionEvaluationResult.disabled(
                    "本机无 docker，Testcontainers 测试跳过（改用 LOCAL 标签直连真实中间件验证）");
        }

        static boolean isDockerAvailable() {
            try {
                Process p = new ProcessBuilder("docker", "info")
                        .redirectErrorStream(true)
                        .start();
                return p.waitFor() == 0;
            } catch (Exception e) {
                return false;
            }
        }
    }
}
