package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.api.RollbackRequest;
import com.fmp.accounting.accounting.domain.AccountingBatch;
import com.fmp.accounting.accounting.domain.RollbackParams;
import com.fmp.accounting.accounting.infra.AccountingBatchMapper;
import com.fmp.accounting.accounting.infra.ReleaseSnapshotMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.batch.BatchLauncher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 回滚批次创建服务（P4-09；概要设计 §6.4）：错误回滚/财务回滚为命令参数显式二选一，
 * 均异步批次执行（202 + batchId，jobType=ACCOUNTING_ROLLBACK），requestId 幂等（重复返回原批次）。
 *
 * <p>创建事务内解析事件最新冻结快照并固定进批次参数（选数视图/事件形态，红线 4：
 * 重跑沿用，不回查当前最新）；扩展行复用 {@code accounting_batch}（batch_job 1:1，
 * request_id 唯一兜底并发幂等；批次状态/计数仍唯一落在 batch_job）。
 */
@Service
public class RollbackService {

    /** 批处理任务类型（BatchHandler SPI 注册键，与生成批次 ACCOUNTING_GENERATION 区分） */
    public static final String JOB_TYPE = "ACCOUNTING_ROLLBACK";

    private static final String TYPE_ERROR = "ERROR";
    private static final String TYPE_FINANCIAL = "FINANCIAL";

    private final BatchLauncher batchLauncher;
    private final AccountingBatchMapper accountingBatchMapper;
    private final ReleaseSnapshotMapper releaseSnapshotMapper;

    public RollbackService(BatchLauncher batchLauncher,
                           AccountingBatchMapper accountingBatchMapper,
                           ReleaseSnapshotMapper releaseSnapshotMapper) {
        this.batchLauncher = batchLauncher;
        this.accountingBatchMapper = accountingBatchMapper;
        this.releaseSnapshotMapper = releaseSnapshotMapper;
    }

    /**
     * 创建回滚批次（202 语义）：requestId 幂等；重复返回原批次。
     */
    @Transactional
    public AccountingBatch create(RollbackRequest request) {
        var existing = accountingBatchMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            return existing.get();
        }
        if (!TYPE_ERROR.equals(request.rollbackType()) && !TYPE_FINANCIAL.equals(request.rollbackType())) {
            throw BizException.badRequest("ACC_ROLLBACK_TYPE_INVALID",
                    "回滚类型须为 ERROR 或 FINANCIAL（操作员显式二选一）：" + request.rollbackType());
        }

        // 事件最新冻结快照（创建时解析固定，红线 4）；事件从未冻结即无法定位选数视图
        Long releaseId = releaseSnapshotMapper.selectLatestReleaseId("accounting_event", request.eventId());
        if (releaseId == null) {
            throw BizException.notFound("ACC_ROLLBACK_EVENT_NOT_FROZEN",
                    "会计事件无冻结快照，无法回滚（eventId=" + request.eventId() + "）");
        }

        RollbackParams params = new RollbackParams(request.rollbackType(), request.eventId(),
                releaseId, request.accountingDateFrom(), request.accountingDateTo(), request.bizNo(),
                request.operator());
        long batchId = batchLauncher.launch(JOB_TYPE, params.toJson(), null);

        var batch = new AccountingBatch(batchId, JOB_TYPE, releaseId, null, request.eventId(),
                request.accountingDateFrom(), request.accountingDateTo(),
                request.requestId(), request.operator(), null, null);
        accountingBatchMapper.insert(batch);
        return batch;
    }
}
