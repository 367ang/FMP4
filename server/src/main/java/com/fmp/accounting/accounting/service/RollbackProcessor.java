package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.domain.AccountingAttempt;
import com.fmp.accounting.accounting.domain.RollbackParams;
import com.fmp.accounting.accounting.infra.AccountingAttemptMapper;
import com.fmp.accounting.accounting.infra.TargetRecordSelectionMapper;
import com.fmp.accounting.posting.domain.Voucher;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.posting.service.VoucherPostingService;
import com.fmp.accounting.posting.service.VoucherRollbackService;
import com.fmp.accounting.shared.batch.BatchItemResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * 回滚逐条处理（P4-09；概要设计 §6.4，单记录独立事务，失败隔离）。
 *
 * <p>错误回滚（前置 GENERATED_ERROR）：校验不存在有效凭证 → CAS 清 remark/batch_id 回 NEW
 * （处理历史保留）；财务回滚（前置未红冲 GENERATED）：凭证逻辑失效 ROLLED_BACK（不物理删除，
 * grilling 决议 D16）→ {@code projection_ledger(REVERSE)} 幂等反向冲减 → 目标回 NEW；
 * REVERSAL 联动分支：回滚冲销凭证时同事务恢复原单 REV_GENERATED→GENERATED（CAS）并清空
 * reversal_date、B 回 NEW——联动恢复与 B 还原在同一事务，无中间态。
 *
 * <p>前置状态不匹配记 SKIPPED 并说明原因（跳过留痕）；REV_GENERATED 记录不可直接财务回滚
 * （提示先回滚冲销凭证）。幂等：回滚后记录回 NEW 被选数自然排除，重复执行无二次冲减；
 * projection_ledger (voucher_id, REVERSE) 唯一兜底回滚重试不重复冲减。
 */
@Service
public class RollbackProcessor {

    private static final String TYPE_ERROR = "ERROR";
    private static final String TYPE_FINANCIAL = "FINANCIAL";

    private final TargetRecordSelectionMapper selectionMapper;
    private final AccountingAttemptMapper attemptMapper;
    private final VoucherPostingService voucherPostingService;
    private final VoucherRollbackService voucherRollbackService;
    private final ProjectionService projectionService;

    public RollbackProcessor(TargetRecordSelectionMapper selectionMapper,
                             AccountingAttemptMapper attemptMapper,
                             VoucherPostingService voucherPostingService,
                             VoucherRollbackService voucherRollbackService,
                             ProjectionService projectionService) {
        this.selectionMapper = selectionMapper;
        this.attemptMapper = attemptMapper;
        this.voucherPostingService = voucherPostingService;
        this.voucherRollbackService = voucherRollbackService;
        this.projectionService = projectionService;
    }

    /**
     * 回滚一条目标记录（事务方法；异常穿出即整体回滚，目标保持原状态可重跑）。
     */
    @Transactional
    public BatchItemResult process(long batchId, RollbackParams params, long targetRecordId) {
        Map<String, Object> status = selectionMapper.selectRecordStatus(targetRecordId);
        if (status == null) {
            appendAttempt(batchId, params, targetRecordId, AccountingAttempt.SKIPPED,
                    "目标记录不存在：" + targetRecordId, null);
            return BatchItemResult.ok("跳过：目标记录不存在");
        }
        int rowVersion = ((Number) status.get("row_version")).intValue();
        String accountingStatus = (String) status.get("accounting_status");

        return switch (params.rollbackType()) {
            case TYPE_ERROR -> rollbackError(batchId, params, targetRecordId, rowVersion, accountingStatus);
            case TYPE_FINANCIAL -> rollbackFinancial(batchId, params, targetRecordId, rowVersion, accountingStatus);
            default -> throw new IllegalStateException("回滚类型非法：" + params.rollbackType());
        };
    }

    // ------------------------------------------------------------- 错误回滚

    /**
     * 错误回滚：GENERATED_ERROR → NEW（清 remark/batch_id，修正后重新生成，红线 5 CAS）。
     */
    private BatchItemResult rollbackError(long batchId, RollbackParams params, long targetRecordId,
                                          int rowVersion, String accountingStatus) {
        if (!"GENERATED_ERROR".equals(accountingStatus)) {
            return skip(batchId, params, targetRecordId,
                    "错误回滚前置状态不匹配（当前 " + accountingStatus + "，须 GENERATED_ERROR）");
        }
        // 前置校验：不存在有效凭证（错误记录不应有账；有则为数据不一致，人工核查）
        List<Voucher> vouchers = voucherPostingService.queryNormalByRecordEvent(targetRecordId, params.eventId());
        boolean hasEffective = vouchers.stream().anyMatch(v -> "EFFECTIVE".equals(v.effectiveStatus().name()));
        if (hasEffective) {
            return skip(batchId, params, targetRecordId,
                    "错误回滚拒绝：目标记录存在有效凭证（数据不一致，须人工核查）");
        }
        if (selectionMapper.markErrorRolledBack(targetRecordId, rowVersion) == 0) {
            throw new IllegalStateException("目标记录状态并发变化，本条失败待重跑：" + targetRecordId);
        }
        appendAttempt(batchId, params, targetRecordId, AccountingAttempt.SUCCEEDED, "错误回滚回 NEW", null);
        return BatchItemResult.ok("错误回滚回 NEW");
    }

    // ------------------------------------------------------------- 财务回滚

    /**
     * 财务回滚：正向事件作用原凭证 NORMAL；冲销事件作用冲销凭证 REVERSAL（联动恢复原单）。
     */
    private BatchItemResult rollbackFinancial(long batchId, RollbackParams params, long targetRecordId,
                                              int rowVersion, String accountingStatus) {
        // 正向事件：REV_GENERATED 不可直接财务回滚（§6.4：须先回滚冲销凭证）
        if ("REV_GENERATED".equals(accountingStatus)) {
            return skip(batchId, params, targetRecordId,
                    "财务回滚拒绝：记录已红冲（REV_GENERATED）——须先回滚其冲销凭证");
        }
        if (!"GENERATED".equals(accountingStatus)) {
            return skip(batchId, params, targetRecordId,
                    "财务回滚前置状态不匹配（当前 " + accountingStatus + "，须未红冲 GENERATED）");
        }

        // 冲销事件路径：目标（取消记录 B）关联的有效冲销凭证 V'
        List<Voucher> reversals = voucherPostingService
                .queryReversalByRecordEvent(targetRecordId, params.eventId());
        if (!reversals.isEmpty()) {
            Voucher reversal = reversals.get(0);
            Voucher original = voucherPostingService.queryVoucher(reversal.reversalOfVoucherId()).orElse(null);
            if (original == null || original.targetRecordId() == null) {
                return skip(batchId, params, targetRecordId,
                        "冲销凭证原单缺失（V'=" + reversal.id() + "），须人工核查");
            }
            Map<String, Object> originalStatus = selectionMapper.selectRecordStatus(original.targetRecordId());
            if (originalStatus == null || !"REV_GENERATED".equals(originalStatus.get("accounting_status"))) {
                return skip(batchId, params, targetRecordId,
                        "原单状态非 REV_GENERATED，联动恢复前置不匹配（须人工核查）");
            }
            int originalRowVersion = ((Number) originalStatus.get("row_version")).intValue();
            return rollbackVoucher(batchId, params, targetRecordId, rowVersion, reversal,
                    original.targetRecordId(), originalRowVersion);
        }

        // 正向事件路径：未红冲的有效正向凭证 V1
        List<Voucher> normals = voucherPostingService.queryNormalByRecordEvent(targetRecordId, params.eventId());
        Voucher original = normals.stream()
                .filter(v -> "EFFECTIVE".equals(v.effectiveStatus().name()))
                .filter(v -> "NONE".equals(v.reversalStatus().name()))
                .findFirst().orElse(null);
        if (original == null) {
            return skip(batchId, params, targetRecordId, "财务回滚跳过：无未红冲的有效凭证可回滚");
        }
        return rollbackVoucher(batchId, params, targetRecordId, rowVersion, original, null, 0);
    }

    /**
     * 凭证逻辑失效 + 投影反向冲减 + 目标还原（同事务；originalRecordId 非空为 REVERSAL 联动恢复）。
     */
    private BatchItemResult rollbackVoucher(long batchId, RollbackParams params, long targetRecordId,
                                            int rowVersion, Voucher voucher,
                                            Long originalRecordId, int originalRowVersion) {
        // 凭证逻辑失效 + 同事务审计（D16：不物理删除，血缘/审计完整；红线 5 CAS；posting 边界）
        if (!voucherRollbackService.markRolledBack(voucher, params.operator(), String.valueOf(batchId))) {
            throw new IllegalStateException("凭证状态并发变化，本条失败待重跑：凭证 " + voucher.id());
        }
        // 投影幂等反向冲减（红线 3/§7.6-6：REVERSE 台账唯一，回滚重试不重复冲减；按原凭证维度冲减，不重算）
        projectionService.reverse(voucher.id(), projectionService.dimensionOf(voucher.id()));

        if (originalRecordId != null) {
            // REVERSAL 联动恢复原单（同事务原子，无中间态）：REV_GENERATED→GENERATED + 清 reversal_date
            if (selectionMapper.markOriginalRestored(originalRecordId, originalRowVersion) == 0) {
                throw new IllegalStateException("原单联动恢复失败，本条整体回滚待重跑：目标 " + targetRecordId);
            }
        }
        // 目标还原 NEW（清批次字段）
        if (selectionMapper.markFinancialRolledBack(targetRecordId, rowVersion) == 0) {
            throw new IllegalStateException("目标记录状态并发变化，本条失败待重跑：" + targetRecordId);
        }

        String remark = originalRecordId != null
                ? "财务回滚冲销凭证 " + voucher.voucherNo() + "，原单联动恢复 GENERATED"
                : "财务回滚凭证 " + voucher.voucherNo() + "（逻辑失效）";
        appendAttempt(batchId, params, targetRecordId, AccountingAttempt.SUCCEEDED, remark, voucher.id());
        return BatchItemResult.ok(remark);
    }

    // ------------------------------------------------------------- 辅助

    private BatchItemResult skip(long batchId, RollbackParams params, long targetRecordId, String reason) {
        appendAttempt(batchId, params, targetRecordId, AccountingAttempt.SKIPPED, reason, null);
        return BatchItemResult.ok("跳过：" + reason);
    }

    private void appendAttempt(long batchId, RollbackParams params, long targetRecordId,
                               String status, String remark, Long voucherId) {
        attemptMapper.insert(new AccountingAttempt(
                null, batchId, targetRecordId, params.releaseId(), status, remark, voucherId, null));
    }
}
