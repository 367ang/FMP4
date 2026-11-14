package com.fmp.accounting.audit.service;

import com.fmp.accounting.audit.domain.AuditAction;
import com.fmp.accounting.audit.domain.AuditLog;
import com.fmp.accounting.audit.domain.SensitiveDataMasker;
import com.fmp.accounting.audit.infra.AuditLogMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 审计追加写服务。
 *
 * <p>红线：只允许追加，无更新/删除接口。敏感凭据在写入前经
 * {@link SensitiveDataMasker} 掩码。
 *
 * <p>事务取舍：默认与调用方<strong>同事务</strong>（{@link Propagation#REQUIRED}），
 * 业务写与审计写同生共死，保证"操作成功必留痕、业务回滚不留痕"。
 * 对失败留痕（result=FAIL）场景由切面在独立事务中调用
 * {@link #appendFailure}，避免业务回滚带走失败日志。
 */
@Service
public class AuditService {

    private final AuditLogMapper mapper;

    public AuditService(AuditLogMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 追加一条成功审计（同事务）。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public Long append(String operator,
                       AuditAction action,
                       String objectType,
                       String objectId,
                       String beforeValue,
                       String afterValue,
                       String requestId,
                       String batchId) {
        return doAppend(operator, action, objectType, objectId,
                beforeValue, afterValue, requestId, batchId,
                AuditLog.AuditResult.SUCCESS, null);
    }

    /**
     * 追加一条失败审计（独立事务，业务回滚仍留痕）。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long appendFailure(String operator,
                              AuditAction action,
                              String objectType,
                              String objectId,
                              String beforeValue,
                              String afterValue,
                              String requestId,
                              String batchId,
                              String failReason) {
        return doAppend(operator, action, objectType, objectId,
                beforeValue, afterValue, requestId, batchId,
                AuditLog.AuditResult.FAIL, failReason);
    }

    private Long doAppend(String operator,
                          AuditAction action,
                          String objectType,
                          String objectId,
                          String beforeValue,
                          String afterValue,
                          String requestId,
                          String batchId,
                          AuditLog.AuditResult result,
                          String failReason) {
        AuditLog log = new AuditLog();
        log.setOperator(operator);
        log.setAction(action);
        log.setObjectType(objectType);
        log.setObjectId(objectId);
        log.setBeforeValue(SensitiveDataMasker.mask(beforeValue));
        log.setAfterValue(SensitiveDataMasker.mask(afterValue));
        log.setRequestId(requestId);
        log.setBatchId(batchId);
        log.setResult(result);
        log.setFailReason(failReason);
        mapper.insert(log);
        return log.getId();
    }
}
