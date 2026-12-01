package com.fmp.accounting.accounting.api;

import com.fmp.accounting.accounting.domain.AccountingBatch;
import com.fmp.accounting.accounting.service.AccountingBatchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 执行批端点（P4-06；概要设计 §6.2/§10.3）：创建异步批次（202 + batchId）、
 * 业务详情（accounting_batch 自身字段，只读）。
 *
 * <p>批次经 shared 批处理 SPI（BatchLauncher）发起，job 模块 worker 认领执行；
 * 批次状态/统计/重跑查询复用 job 模块 {@code /api/v1/batch-jobs/{id}}（batch_job 唯一来源）。
 */
@Tag(name = "accounting-batches", description = "会计引擎 · 执行批")
@RestController
@RequestMapping("/api/v1/accounting-batches")
@Validated
public class AccountingBatchController {

    private final AccountingBatchService accountingBatchService;

    public AccountingBatchController(AccountingBatchService accountingBatchService) {
        this.accountingBatchService = accountingBatchService;
    }

    @Operation(summary = "创建执行批",
            description = "异步创建账务生成批次（202 + batchId）：requestId 幂等（重复返回原批次）；"
                    + "批次固定 release_id（红线 4），执行由 job worker 认领，逐条独立事务失败隔离。"
                    + "批次状态/统计经 GET /api/v1/batch-jobs/{id} 轮询。")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public AccountingBatchCreateResponse create(@Valid @RequestBody AccountingBatchCreateRequest request) {
        AccountingBatch batch = accountingBatchService.create(request);
        return new AccountingBatchCreateResponse(batch.batchId());
    }

    @Operation(summary = "执行批业务详情",
            description = "返回 accounting_batch 自身字段（accounting 事件/日期范围/release_id/request_id/"
                    + "created_by/创建时间与日期窗口，工单 11）；只读，不存在 404（统一错误体）。"
                    + "批次状态、item 统计与来源计划任务（scheduledJobId → 版本来源计划/手动）"
                    + "经 GET /api/v1/batch-jobs/{id} 获取，前端组合两者。")
    @GetMapping("/{id}")
    public AccountingBatchDetailResponse get(@PathVariable("id") long id) {
        return AccountingBatchDetailResponse.from(accountingBatchService.getById(id));
    }
}
