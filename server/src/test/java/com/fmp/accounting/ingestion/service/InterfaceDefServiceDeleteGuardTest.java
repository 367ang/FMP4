package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.domain.InterfaceDef;
import com.fmp.accounting.ingestion.infra.DataRuleMapper;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceFieldDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceVersionMapper;
import com.fmp.accounting.shared.api.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 接口删除保护单元测试（P3-06）：已被数据规则绑定的接口不可物理删除，
 * 未绑定时既有删除路径不受影响（引用完整性由应用层前置校验兜底）。
 */
@ExtendWith(MockitoExtension.class)
class InterfaceDefServiceDeleteGuardTest {

    @Mock
    private InterfaceDefMapper interfaceDefMapper;

    @Mock
    private InterfaceFieldDefMapper interfaceFieldDefMapper;

    @Mock
    private InterfaceVersionMapper interfaceVersionMapper;

    @Mock
    private DataRuleMapper dataRuleMapper;

    @InjectMocks
    private InterfaceDefService interfaceDefService;

    @Test
    void 被数据规则绑定的接口拒绝删除() {
        when(interfaceDefMapper.selectById(1L)).thenReturn(Optional.of(def(1L, "DRAFT")));
        when(interfaceVersionMapper.selectMaxVersionNo(1L)).thenReturn(null);
        when(dataRuleMapper.countByInterfaceId(1L)).thenReturn(2L);

        assertThatThrownBy(() -> interfaceDefService.delete(1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_BOUND_BY_DATA_RULE");

        // 绑定保护先于删除动作：字段行与头均不被删除
        verify(interfaceFieldDefMapper, never()).deleteByInterfaceId(anyLong());
        verify(interfaceDefMapper, never()).deleteById(anyLong());
    }

    @Test
    void 未绑定的接口保持既有删除路径() {
        when(interfaceDefMapper.selectById(1L)).thenReturn(Optional.of(def(1L, "DRAFT")));
        when(interfaceVersionMapper.selectMaxVersionNo(1L)).thenReturn(null);
        when(dataRuleMapper.countByInterfaceId(1L)).thenReturn(0L);

        assertThatCode(() -> interfaceDefService.delete(1L)).doesNotThrowAnyException();

        verify(interfaceFieldDefMapper).deleteByInterfaceId(1L);
        verify(interfaceDefMapper).deleteById(1L);
    }

    /** DRAFT 接口头（仅删除保护相关字段） */
    private static InterfaceDef def(Long id, String status) {
        return new InterfaceDef(id, "PAY_ORDER", "付款单接口", null, status,
                "req-it", 0L, null, null);
    }
}
