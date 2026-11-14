package com.fmp.accounting.audit.service;

import com.fmp.accounting.audit.domain.AuditAction;
import com.fmp.accounting.audit.domain.AuditLog;
import com.fmp.accounting.audit.infra.AuditLogMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

/**
 * AuditService 追加写服务单元测试。
 */
@ExtendWith(MockitoExtension.class)
class AuditServiceTest {

    @Mock
    private AuditLogMapper mapper;

    @InjectMocks
    private AuditService service;

    @Test
    void append写入成功结果() {
        service.append("alice", AuditAction.CREATE, "subject", "1001",
                null, "{\"name\":\"应收账款\"}", "req-1", "batch-1");

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(mapper).insert(captor.capture());
        AuditLog log = captor.getValue();
        assertThat(log.getOperator()).isEqualTo("alice");
        assertThat(log.getAction()).isEqualTo(AuditAction.CREATE);
        assertThat(log.getObjectType()).isEqualTo("subject");
        assertThat(log.getObjectId()).isEqualTo("1001");
        assertThat(log.getResult()).isEqualTo(AuditLog.AuditResult.SUCCESS);
        assertThat(log.getFailReason()).isNull();
        assertThat(log.getRequestId()).isEqualTo("req-1");
        assertThat(log.getBatchId()).isEqualTo("batch-1");
    }

    @Test
    void append前后值中的敏感凭据被掩码() {
        service.append("bob", AuditAction.UPDATE, "config", "c1",
                "{\"password\":\"old-pwd\",\"name\":\"keep1\"}",
                "{\"password\":\"new-pwd\",\"name\":\"keep2\"}",
                null, null);

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(mapper).insert(captor.capture());
        AuditLog log = captor.getValue();
        assertThat(log.getBeforeValue()).doesNotContain("old-pwd");
        assertThat(log.getAfterValue()).doesNotContain("new-pwd");
        assertThat(log.getBeforeValue()).contains("\"password\":\"***\"");
        assertThat(log.getAfterValue()).contains("\"password\":\"***\"");
    }

    @Test
    void appendFailure写入失败结果与原因() {
        service.appendFailure("carol", AuditAction.DELETE, "voucher", "v9",
                null, null, "req-9", null, "业务校验失败");

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(mapper).insert(captor.capture());
        AuditLog log = captor.getValue();
        assertThat(log.getResult()).isEqualTo(AuditLog.AuditResult.FAIL);
        assertThat(log.getFailReason()).isEqualTo("业务校验失败");
    }
}
