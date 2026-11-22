package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.domain.AccountingAttempt;
import com.fmp.accounting.accounting.domain.BatchParams;
import com.fmp.accounting.accounting.domain.EventSourceSnapshot;
import com.fmp.accounting.accounting.domain.ReversalAttributes;
import com.fmp.accounting.accounting.infra.AccountingAttemptMapper;
import com.fmp.accounting.accounting.infra.ReleaseSnapshotMapper;
import com.fmp.accounting.accounting.infra.TargetRecordSelectionMapper;
import com.fmp.accounting.posting.domain.ReversalCommand;
import com.fmp.accounting.posting.domain.ReversalResult;
import com.fmp.accounting.posting.service.VoucherPostingService;
import com.fmp.accounting.posting.service.VoucherReversalService;
import com.fmp.accounting.shared.batch.BatchItemResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 冲销事件处理路径（P4-06；概要设计 §6.5 运行时，调用 P4-10 统一冲销服务）。
 *
 * <p>单记录短事务（失败隔离）：确定性业务失败走六失败分支——B 置 GENERATED_ERROR + 完整 remark +
 * attempt(FAILED)（可重试自愈、不污染账表）；并发/意外失败（如先到先得竞态）以异常穿出事务回滚，
 * B 保持 NEW 由重跑覆盖——三防线（CAS/红冲唯一/台账唯一）保证不重复入账。
 *
 * <p>六失败分支（任务包 06）：原单不存在 / 关联键命中多条 / 原单 NEW / 原单 GENERATED_ERROR /
 * 原凭证已 ROLLED_BACK / 原凭证已有有效红冲。全部校验在调用统一冲销服务前完成——
 * 校验通过后的竞态失败以异常回滚，避免「部分联动已写但分支失败」的不一致提交。
 */
@Service
public class ReversalProcessor {

    /** 动态视图/列名安全格式（快照值校验，红线 9） */
    private static final String IDENTIFIER = "^[a-z_][a-z0-9_]*$";

    private final TargetRecordSelectionMapper selectionMapper;
    private final AccountingAttemptMapper attemptMapper;
    private final ReleaseSnapshotMapper releaseSnapshotMapper;
    private final VoucherPostingService voucherPostingService;
    private final VoucherReversalService voucherReversalService;

    public ReversalProcessor(TargetRecordSelectionMapper selectionMapper,
                             AccountingAttemptMapper attemptMapper,
                             ReleaseSnapshotMapper releaseSnapshotMapper,
                             VoucherPostingService voucherPostingService,
                             VoucherReversalService voucherReversalService) {
        this.selectionMapper = selectionMapper;
        this.attemptMapper = attemptMapper;
        this.releaseSnapshotMapper = releaseSnapshotMapper;
        this.voucherPostingService = voucherPostingService;
        this.voucherReversalService = voucherReversalService;
    }

    /** 校验通过的定位结果（关联键定位的原单与凭证），事务内局部传递 */
    private record Located(Long originalVoucherId, LocalDate cancelDate) {
    }

    /** 分支处理结果：failure 非空为确定性失败分支；否则 located 为定位结果 */
    private record Outcome(String failure, Located located) {
    }

    /**
     * 处理一条取消记录 B（事务方法；由 handler 逐条调用，异常穿出即整体回滚）。
     */
    @Transactional
    public BatchItemResult process(long batchId, BatchParams params, long bRecordId) {
        Map<String, Object> bStatus = selectionMapper.selectRecordStatus(bRecordId);
        if (bStatus == null) {
            // 选数刚选出即消失：无可 CAS 行，attempt 留痕供排查
            appendAttempt(batchId, params, bRecordId, AccountingAttempt.FAILED, "目标记录不存在：" + bRecordId, null);
            return BatchItemResult.fail("目标记录不存在：" + bRecordId);
        }
        int bRowVersion = ((Number) bStatus.get("row_version")).intValue();
        // queryForMap 的 DATE 列为 java.sql.Date，统一转 LocalDate
        LocalDate cancelDate = asLocalDate(bStatus.get("accounting_date"));

        Outcome outcome = locate(params, bRecordId, bStatus);
        if (outcome.failure() != null) {
            if (selectionMapper.markGeneratedError(bRecordId, batchId, bRowVersion, outcome.failure()) == 0) {
                throw new IllegalStateException("取消记录状态并发变化，本条失败待重跑：" + bRecordId);
            }
            appendAttempt(batchId, params, bRecordId, AccountingAttempt.FAILED, outcome.failure(), null);
            return BatchItemResult.fail(outcome.failure());
        }

        // 校验全部通过：统一冲销服务（同事务写 V'+分录、负向投影、互链、A 联动、审计），
        // 竞态失败（先到先得等）以异常穿出 → 本事务回滚（B 保持 NEW 可重试）
        ReversalResult result = voucherReversalService.reverse(new ReversalCommand(
                outcome.located().originalVoucherId(), cancelDate, "batch-worker",
                null, batchId, params.eventId(), bRecordId));

        if (selectionMapper.markGenerated(bRecordId, batchId, bRowVersion) == 0) {
            // B 已被并发处理：回滚统一冲销的写入，保持 NEW
            throw new IllegalStateException("取消记录已被并发处理，本条回滚待重跑：" + bRecordId);
        }
        appendAttempt(batchId, params, bRecordId, AccountingAttempt.SUCCEEDED,
                "冲销凭证 " + result.reversalVoucherNo(), result.reversalVoucherId());
        return BatchItemResult.ok("冲销凭证 " + result.reversalVoucherNo());
    }

    // ------------------------------------------------------------- 六失败分支

    private Outcome locate(BatchParams params, long bRecordId, Map<String, Object> bStatus) {
        String eventContent = releaseSnapshotMapper.selectContentJson(params.releaseId());
        String eventDependency = releaseSnapshotMapper.selectDependencyJson(params.releaseId());
        if (eventContent == null || eventContent.isBlank()) {
            return new Outcome("会计事件级快照不存在：" + params.releaseId(), null);
        }
        ReversalAttributes attrs = ReversalAttributes.parse(eventContent, eventDependency);
        if (attrs == null) {
            return new Outcome("会计事件快照缺少冲销三属性（非冲销事件误入冲销路径）", null);
        }
        requireIdentifier(attrs.forwardBaseView(), "forwardEvent.baseView");
        requireIdentifier(attrs.keyBField(), "reverseKeyBField");
        requireIdentifier(attrs.keyAField(), "reverseKeyAField");

        // B 侧视图 = 冲销事件自身绑定来源（事件级快照 dependency.eventSource.baseView，02BE 格式）
        String bView = resolveBView(params, eventDependency);

        // 关联键 B 侧取值（B 侧字段 = reverseKeyBField）
        List<Object> values = selectionMapper.selectRelationValue(bView, attrs.keyBField(), bRecordId);
        if (values.isEmpty() || values.get(0) == null) {
            return new Outcome("关联键字段为空，无法定位原单（B=" + bRecordId
                    + "，字段 " + attrs.keyBField() + "）", null);
        }
        String relationValue = values.get(0).toString();

        // A 侧反查（A 视图 = dependency.forwardEvent.baseView，A 侧字段 = reverseKeyAField；
        // LIMIT 2：命中 0/多判别；据 dependency.forwardEvent 定位，不回查当前配置——红线 4）
        List<Long> aIds = selectionMapper.selectTargetIdsByRelation(
                attrs.forwardBaseView(), attrs.keyAField(), relationValue);
        if (aIds.isEmpty()) {
            return new Outcome("原单不存在（关联键 " + attrs.keyAField() + "=" + relationValue + "）", null);
        }
        if (aIds.size() > 1) {
            return new Outcome("关联键命中多条（" + aIds.size() + " 条），需人工核对关联键质量", null);
        }
        Long aId = aIds.get(0);

        // A 状态分支：NEW / GENERATED_ERROR 不可冲销（跨月取消的 B 先失败后自愈口径）
        Map<String, Object> aStatus = selectionMapper.selectRecordStatus(aId);
        String aAccountingStatus = (String) aStatus.get("accounting_status");
        if ("NEW".equals(aAccountingStatus)) {
            return new Outcome("原单未入账（NEW），取消先于正向到达——可重试自愈", null);
        }
        if ("GENERATED_ERROR".equals(aAccountingStatus)) {
            return new Outcome("原单生成失败（GENERATED_ERROR），无可冲销凭证——可重试自愈", null);
        }
        if (!"GENERATED".equals(aAccountingStatus)) {
            return new Outcome("原单状态不可冲销：" + aAccountingStatus, null);
        }

        // 原凭证分支：无凭证 / 已回滚失效 / 已有有效红冲
        var vouchers = voucherPostingService.queryNormalByRecordEvent(aId, attrs.forwardEventId());
        if (vouchers.isEmpty()) {
            return new Outcome("原单状态为 GENERATED 但无正向凭证，数据不一致（A=" + aId + "）", null);
        }
        var active = vouchers.stream()
                .filter(v -> "EFFECTIVE".equals(v.effectiveStatus().name()))
                .toList();
        if (active.isEmpty()) {
            return new Outcome("原凭证已回滚失效（ROLLED_BACK），不可冲销", null);
        }
        var normal = active.stream()
                .filter(v -> "NONE".equals(v.reversalStatus().name()))
                .toList();
        if (normal.isEmpty()) {
            return new Outcome("原凭证已有有效红冲（先到先得，同一原凭证仅一张有效红冲）", null);
        }
        return new Outcome(null, new Located(normal.get(0).id(),
                asLocalDate(bStatus.get("accounting_date"))));
    }

    /**
     * B 侧视图：冲销事件自身绑定来源（事件级快照 dependency.eventSource.baseView，02BE 格式）。
     */
    private String resolveBView(BatchParams params, String eventDependencyJson) {
        if (eventDependencyJson != null && !eventDependencyJson.isBlank()) {
            try {
                var dep = new com.fasterxml.jackson.databind.ObjectMapper()
                        .readTree(eventDependencyJson);
                var eventSource = dep.get("eventSource");
                if (eventSource != null && !eventSource.isNull()) {
                    String baseView = eventSource.path("baseView").asText(null);
                    if (baseView != null) {
                        requireIdentifier(baseView, "eventSource.baseView");
                        return baseView;
                    }
                }
            } catch (Exception e) {
                throw new IllegalStateException("事件级快照 dependency 解析失败", e);
            }
        }
        // 事件级快照未携带 eventSource（02BE 前的过渡形态）：回退事件来源快照 baseView
        if (params.sourceReleaseId() == null) {
            throw new IllegalStateException("事件级快照未携带来源引用且未指定来源快照");
        }
        String content = releaseSnapshotMapper.selectContentJson(params.sourceReleaseId());
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("事件来源快照不存在：" + params.sourceReleaseId());
        }
        EventSourceSnapshot snapshot = EventSourceSnapshot.parse(content, null);
        requireIdentifier(snapshot.baseView(), "baseView");
        return snapshot.baseView();
    }

    private void requireIdentifier(String value, String field) {
        if (value == null || !value.matches(IDENTIFIER)) {
            throw new IllegalStateException("快照动态标识不合法（" + field + "=" + value + "）");
        }
    }

    /** queryForMap 的 DATE 列（java.sql.Date）转 LocalDate */
    private static LocalDate asLocalDate(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate localDate) {
            return localDate;
        }
        return ((java.sql.Date) value).toLocalDate();
    }

    private void appendAttempt(long batchId, BatchParams params, long targetRecordId,
                               String status, String remark, Long voucherId) {
        attemptMapper.insert(new AccountingAttempt(
                null, batchId, targetRecordId, params.releaseId(), status, remark, voucherId, null));
    }
}
