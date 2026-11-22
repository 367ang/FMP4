package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.api.AccountingBatchCreateRequest;
import com.fmp.accounting.accounting.domain.AccountingBatch;
import com.fmp.accounting.accounting.domain.BatchParams;
import com.fmp.accounting.accounting.infra.AccountingBatchMapper;
import com.fmp.accounting.shared.batch.BatchLauncher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 执行批创建服务（P4-06；概要设计 §6.2）。
 *
 * <p>单事务完成：requestId 幂等检查 → {@link BatchLauncher#launch} 创建 batch_job（PENDING，
 * worker 认领执行）→ 同事务写 {@code accounting_batch} 扩展行（batch_id 1:1，红线 4 版本固定）。
 * 重复 requestId 返回原批次（唯一索引兜底并发）。
 *
 * <p>执行由 job 模块 worker 认领并经 {@link AccountingBatchHandler} 回调业务逻辑；
 * 批次状态/统计查询走既有 job 模块 {@code /api/v1/batch-jobs/{id}} 端点（batch_job 唯一来源）。
 */
@Service
public class AccountingBatchService {

    /** 批处理任务类型（BatchHandler SPI 注册键） */
    public static final String JOB_TYPE = "ACCOUNTING_GENERATION";

    private final BatchLauncher batchLauncher;
    private final AccountingBatchMapper accountingBatchMapper;

    public AccountingBatchService(BatchLauncher batchLauncher, AccountingBatchMapper accountingBatchMapper) {
        this.batchLauncher = batchLauncher;
        this.accountingBatchMapper = accountingBatchMapper;
    }

    /**
     * 创建执行批（202 语义）：requestId 幂等；重复返回原批次。
     */
    @Transactional
    public AccountingBatch create(AccountingBatchCreateRequest request) {
        var existing = accountingBatchMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            return existing.get();
        }

        BatchParams params = new BatchParams(
                request.accountingEventReleaseId(), request.eventSourceReleaseId(), request.eventId(),
                request.accountingDateFrom(), request.accountingDateTo(), request.reversal());
        long batchId = batchLauncher.launch(JOB_TYPE, params.toJson(), null);

        var batch = new AccountingBatch(batchId, request.accountingEventReleaseId(), request.eventId(),
                request.accountingDateFrom(), request.accountingDateTo(),
                request.requestId(), request.createdBy(), null);
        accountingBatchMapper.insert(batch);
        return batch;
    }
}
