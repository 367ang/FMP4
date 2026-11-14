package com.fmp.accounting.shared.api;

import com.fmp.accounting.shared.support.IdempotencyKeyStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 幂等键演示命令端点（P1-08-d / R2）：同 requestId 重复请求返回原结果。
 *
 * <p>仅作 R2 能力验证样本，不承担业务语义；正式命令端点（创建/回滚/红冲/复核）
 * 复用 {@link IdempotencyKeyStore} 即可（概要设计 §10.1：命令携带 requestId，服务端唯一防重）。
 */
@RestController
@RequestMapping("/api/v1/idempotency")
public class IdempotencyDemoController {

    private final IdempotencyKeyStore idempotencyKeyStore;

    /** 命令真实执行次数：重复请求不递增即证明未重复执行（返回原结果） */
    private final AtomicLong executionCount = new AtomicLong(0);

    public IdempotencyDemoController(IdempotencyKeyStore idempotencyKeyStore) {
        this.idempotencyKeyStore = idempotencyKeyStore;
    }

    public record CommandRequest(String requestId, String command) {
    }

    public record CommandResult(String requestId, String command, long executionSeq) {
    }

    public record CommandResponse(CommandResult result, boolean replayed, long totalExecutions) {
    }

    @PostMapping("/demo")
    public ResponseEntity<?> execute(@RequestBody CommandRequest request) {
        if (request.requestId() == null || request.requestId().isBlank()) {
            return ResponseEntity.badRequest()
                    .body(new ErrorBody("REQUEST_ID_REQUIRED", "requestId 必输"));
        }
        // 执行前快照：executeOnce 未触发真实命令（命中缓存）时计数不变 → 本次为重复请求
        long before = executionCount.get();
        CommandResult result = idempotencyKeyStore.executeOnce(
                request.requestId(),
                Duration.ofHours(24),
                CommandResult.class,
                () -> new CommandResult(request.requestId(), request.command(),
                        executionCount.incrementAndGet()));
        boolean replayed = executionCount.get() == before;
        return ResponseEntity.ok(new CommandResponse(result, replayed, executionCount.get()));
    }

    private record ErrorBody(String code, String message) {
    }
}
