package com.fmp.accounting.accounting.api;

import com.fmp.accounting.accounting.service.RollbackService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 回滚端点（P4-09；概要设计 §6.4）：创建异步回滚批次（202 + batchId）。
 *
 * <p>错误回滚/财务回滚均为异步批次（复用 job 框架，jobType=ACCOUNTING_ROLLBACK），
 * 逐条独立事务 + 前置状态 CAS + 投影幂等；批次状态/统计经既有
 * {@code GET /api/v1/batch-jobs/{id}} 轮询（batch_job 唯一来源）。
 */
@Tag(name = "accounting-rollbacks", description = "账务处理 · 回滚")
@RestController
@RequestMapping("/api/v1/accounting-rollbacks")
@Validated
public class RollbackController {

    private final RollbackService rollbackService;

    public RollbackController(RollbackService rollbackService) {
        this.rollbackService = rollbackService;
    }

    @Operation(summary = "创建回滚批次",
            description = "错误回滚（GENERATED_ERROR→NEW）/ 财务回滚（GENERATED→ROLLED_BACK 逻辑失效）"
                    + "均为命令参数显式二选一；异步批次执行（202 + batchId），requestId 幂等（重复返回原批次）；"
                    + "逐条前置状态不匹配记跳过并说明原因；REVERSAL 冲销凭证回滚联动恢复原单。")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RollbackResponse create(@Valid @RequestBody RollbackRequest request) {
        return new RollbackResponse(rollbackService.create(request).batchId());
    }
}
