package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.infra.IngestRequestMapper;
import com.fmp.accounting.shared.batch.BatchContext;
import com.fmp.accounting.shared.batch.BatchHandler;
import com.fmp.accounting.shared.batch.BatchItemResult;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 接口同步批处理器（P3-11 / issue #15）：job 框架 shared {@link BatchHandler} SPI 的
 * 第一个业务使用方——把「待同步/同步失败的接入批次」接入定时任务链路。
 *
 * <p>选数（{@code selectItemKeys}）：接入请求 {@code ingest_request.status} 为
 * VALIDATED（待同步/规则补同步）或 SYNC_FAILED（同步失败待重试）且存在未终态行
 * （行状态 VALIDATED/SYNC_FAILED）；item_key = ingest_request.id 字符串。
 * 已终态批次（SYNCED/REJECTED）由状态条件自然排除，不重复进入。
 *
 * <p>逐条处理（{@code processItem}）：调 {@link TargetSyncService#syncRetry} 重跑入口——
 * SYNC_FAILED 行重试、SYNCED 行跳过不重复写、重跑沿用原固定版本
 * （{@code sync_release_ids}，红线 4）；结果摘要（同步状态 + 行数统计/失败原因）进入
 * batch_item.result_message 承载运行日志（验收 2）。无待同步行的批次返回成功（无操作）。
 *
 * <p>边界：本类不读写 {@code batch_job}/{@code batch_item}（业务模块经 shared SPI 交互，
 * 模块边界 ArchUnit 强制）；batchId 参数为 batch_job 关联标识，业务选数只依赖
 * ingestion 自有表。并发安全由 worker 侧同类型互斥（advisory lock）保证——同一时刻
 * 只有一个 INGESTION_SYNC 批次在处理；单 item 幂等由 syncRetry 内部状态机与
 * target_record.source_record_key 唯一兜底。
 */
@Service
public class IngestionSyncBatchHandler implements BatchHandler {

    /** 任务类型（scheduled_job 种子与 batch_job.job_type；调度器按此对接 handler）。 */
    public static final String JOB_TYPE = "INGESTION_SYNC";

    private static final String STATUS_SYNC_FAILED = "SYNC_FAILED";

    private final IngestRequestMapper requestMapper;
    private final TargetSyncService targetSyncService;

    public IngestionSyncBatchHandler(IngestRequestMapper requestMapper,
                                     TargetSyncService targetSyncService) {
        this.requestMapper = requestMapper;
        this.targetSyncService = targetSyncService;
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    /**
     * 批次准备：ingestion 无业务扩展批次表，空实现（批次壳信息由 batch_job 承载）。
     */
    @Override
    public void prepare(BatchContext context, String params) {
        // 空实现：接口同步批次无额外业务扩展表
    }

    /**
     * 选待处理接入批次（确定性：id 升序）。
     */
    @Override
    public List<String> selectItemKeys(long batchId, String params) {
        return requestMapper.selectSyncPendingIds().stream()
                .map(String::valueOf)
                .toList();
    }

    /**
     * 重跑一个接入批次：失败重试/补同步（SYNCED 行跳过、重跑沿用原固定版本）。
     */
    @Override
    public BatchItemResult processItem(long batchId, String itemKey, String params) {
        long requestId;
        try {
            requestId = Long.parseLong(itemKey);
        } catch (NumberFormatException e) {
            return BatchItemResult.fail("itemKey 非接入批次 ID：" + itemKey);
        }
        TargetSyncService.SyncOutcome outcome = targetSyncService.syncRetry(requestId);
        boolean success = !STATUS_SYNC_FAILED.equals(outcome.syncStatus());
        String message = outcome.syncStatus() + "：" + outcome.syncMessage();
        return success ? BatchItemResult.ok(message) : BatchItemResult.fail(message);
    }
}
