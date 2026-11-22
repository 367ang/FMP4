package com.fmp.accounting.posting.service;

import com.fmp.accounting.audit.domain.AuditAction;
import com.fmp.accounting.audit.service.AuditService;
import com.fmp.accounting.posting.domain.Voucher;
import com.fmp.accounting.posting.infra.VoucherMapper;
import com.fmp.accounting.shared.support.CanonicalJson;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 凭证财务回滚服务（P4-09；概要设计 §6.4）：凭证逻辑失效（EFFECTIVE → ROLLED_BACK，
 * 不物理删除，grilling 决议 D16）+ 同事务审计留痕（红线 10）。
 *
 * <p>posting 拥有凭证事实与审计写入（VoucherReversalService 同款边界：accounting
 * 不依赖 audit，ArchUnit 调用方向白名单）；投影反向冲减与目标记录状态还原由调用方
 * （accounting 回滚处理器）在同一本地事务内编排（红线 3）。
 */
@Service
public class VoucherRollbackService {

    private final VoucherMapper voucherMapper;
    private final AuditService auditService;

    public VoucherRollbackService(VoucherMapper voucherMapper, AuditService auditService) {
        this.voucherMapper = voucherMapper;
        this.auditService = auditService;
    }

    /**
     * 凭证逻辑失效（红线 5 CAS：EFFECTIVE → ROLLED_BACK）+ 同事务审计。
     *
     * @return false 表示前置状态不匹配或版本冲突，调用方停止
     */
    @Transactional
    public boolean markRolledBack(Voucher voucher, String operator, String batchId) {
        if (voucherMapper.casMarkRolledBack(voucher.id(), voucher.rowVersion()) == 0) {
            return false;
        }
        String before = CanonicalJson.serialize(Map.of(
                "voucherNo", voucher.voucherNo(),
                "effectiveStatus", "EFFECTIVE"));
        String after = CanonicalJson.serialize(Map.of(
                "voucherNo", voucher.voucherNo(),
                "effectiveStatus", "ROLLED_BACK"));
        auditService.append(operator, AuditAction.ROLLBACK, "VOUCHER",
                String.valueOf(voucher.id()), before, after, null, batchId);
        return true;
    }
}
