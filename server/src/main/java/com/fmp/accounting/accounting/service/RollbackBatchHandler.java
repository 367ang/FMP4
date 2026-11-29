package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.domain.ReversalAttributes;
import com.fmp.accounting.accounting.domain.RollbackParams;
import com.fmp.accounting.accounting.infra.ReleaseSnapshotMapper;
import com.fmp.accounting.accounting.infra.TargetRecordSelectionMapper;
import com.fmp.accounting.shared.batch.BatchContext;
import com.fmp.accounting.shared.batch.BatchHandler;
import com.fmp.accounting.shared.batch.BatchItemResult;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 回滚批处理处理器（P4-09；概要设计 §6.4，jobType=ACCOUNTING_ROLLBACK）。
 *
 * <p>选数按事件最新冻结快照 baseView（创建时固定进批次参数，红线 4）+ 回滚类型前置状态集合
 * + 日期范围 + 可选 bizNo；逐条经 {@link RollbackProcessor}（单记录独立事务，失败隔离）。
 * 幂等：已回滚记录（NEW）被前置状态选数自然排除，重跑不重复执行。
 *
 * <p>事件形态判定：冲销事件（reverseBaseOriginal=true，快照三属性）的财务回滚作用于冲销凭证
 * （REVERSAL 联动分支）；正向事件作用于原凭证（NORMAL）。
 */
@Service
public class RollbackBatchHandler implements BatchHandler {

    private static final String TYPE_ERROR = "ERROR";
    private static final String TYPE_FINANCIAL = "FINANCIAL";

    /** 动态视图标识安全格式（快照值校验，红线 9） */
    private static final String IDENTIFIER = "^[a-z_][a-z0-9_]*$";

    private final ReleaseSnapshotMapper releaseSnapshotMapper;
    private final TargetRecordSelectionMapper selectionMapper;
    private final RollbackProcessor rollbackProcessor;

    public RollbackBatchHandler(ReleaseSnapshotMapper releaseSnapshotMapper,
                                TargetRecordSelectionMapper selectionMapper,
                                RollbackProcessor rollbackProcessor) {
        this.releaseSnapshotMapper = releaseSnapshotMapper;
        this.selectionMapper = selectionMapper;
        this.rollbackProcessor = rollbackProcessor;
    }

    @Override
    public String jobType() {
        return RollbackService.JOB_TYPE;
    }

    /** 扩展行在创建事务已写，重跑无需重复准备（幂等）。 */
    @Override
    public void prepare(BatchContext context, String params) {
        // 空操作（幂等）
    }

    /**
     * 选数：前置状态集合（ERROR=GENERATED_ERROR；FINANCIAL 正向=GENERATED/REV_GENERATED；
     * FINANCIAL 冲销事件=GENERATED）+ 日期范围 + 可选 bizNo。
     * 已回滚记录（NEW）被选数自然排除，重跑不重复执行。
     */
    @Override
    public List<String> selectItemKeys(long batchId, String params) {
        RollbackParams p = RollbackParams.fromJson(params);
        String content = releaseSnapshotMapper.selectContentJson(p.releaseId());
        String dependency = releaseSnapshotMapper.selectDependencyJson(p.releaseId());
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("会计事件快照不存在：" + p.releaseId());
        }
        boolean reversalEvent = ReversalAttributes.parse(content, dependency) != null;
        List<String> statuses = switch (p.rollbackType()) {
            case TYPE_ERROR -> List.of("GENERATED_ERROR");
            case TYPE_FINANCIAL -> reversalEvent
                    ? List.of("GENERATED") : List.of("GENERATED", "REV_GENERATED");
            default -> throw new IllegalStateException("回滚类型非法：" + p.rollbackType());
        };
        String baseView = baseViewOf(dependency, p.releaseId());
        return selectionMapper.selectForRollback(baseView, statuses, p.dateFrom(), p.dateTo(), p.bizNo())
                .stream().map(String::valueOf).toList();
    }

    @Override
    public BatchItemResult processItem(long batchId, String itemKey, String params) {
        RollbackParams p = RollbackParams.fromJson(params);
        return rollbackProcessor.process(batchId, p, Long.parseLong(itemKey));
    }

    /**
     * 事件来源逻辑视图（dependency.eventSource.baseView，快照值格式校验，红线 9）。
     */
    private String baseViewOf(String dependencyJson, Long releaseId) {
        if (dependencyJson == null || dependencyJson.isBlank()) {
            throw new IllegalStateException("事件快照缺少 dependency（release=" + releaseId + "）");
        }
        try {
            var root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(dependencyJson);
            String baseView = root.path("eventSource").path("baseView").asText(null);
            if (baseView == null || !baseView.matches(IDENTIFIER)) {
                throw new IllegalStateException("事件快照来源视图标识非法（baseView=" + baseView + "）");
            }
            return baseView;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("事件快照 dependency 解析失败", e);
        }
    }
}
