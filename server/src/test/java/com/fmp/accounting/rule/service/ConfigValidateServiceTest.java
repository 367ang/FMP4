package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.api.MappingValidationError;
import com.fmp.accounting.rule.api.MappingValidationResponse;
import com.fmp.accounting.rule.domain.MappingDef;
import com.fmp.accounting.rule.domain.MappingItem;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterFieldMetaMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
import com.fmp.accounting.rule.infra.MappingDefMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.masterdata.service.ValueSetReadService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * 冻结前完整性校验单元测试（P2-16，Mockito）：覆盖真实库外键/唯一索引兜底下
 * 无法造数的分支——引用值集不存在、重复目标列路径定位与规则码转换。
 */
@ExtendWith(MockitoExtension.class)
class ConfigValidateServiceTest {

    @Mock
    private FilterGroupMapper filterGroupMapper;
    @Mock
    private FilterConditionMapper filterConditionMapper;
    @Mock
    private FilterFieldMetaMapper filterFieldMetaMapper;
    @Mock
    private MappingDefMapper mappingDefMapper;
    @Mock
    private MappingItemMapper mappingItemMapper;
    @Mock
    private ValueSetReadService valueSetReadService;
    @Mock
    private MappingDefService mappingDefService;

    @InjectMocks
    private ConfigValidateService service;

    private static final MappingDef DEF = new MappingDef(1L, "M1", "映射", "DRAFT",
            LocalDate.of(2026, 1, 1), null, null, 0L, null, null);

    @Test
    void mapping引用值集不存在转RULE_VALIDATE_VALUE_SET_NOT_FOUND() {
        when(mappingDefMapper.selectById(1L)).thenReturn(Optional.of(DEF));
        when(mappingItemMapper.selectByMappingId(1L)).thenReturn(List.of(item(10L, "direction", "VALUESET", 999L)));
        when(mappingDefService.validate(1L)).thenReturn(new MappingValidationResponse(false, List.of(
                new MappingValidationError(10L, "direction", "VALUE_SET_NOT_FOUND", "值集不存在：id=999"))));
        when(valueSetReadService.findById(999L)).thenReturn(Optional.empty());

        var result = service.validate("mapping_def", 1L);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anySatisfy(e -> {
            assertThat(e.path()).isEqualTo("mapping_item[0].valueSetId");
            assertThat(e.rule()).isEqualTo("RULE_VALIDATE_VALUE_SET_NOT_FOUND");
            assertThat(e.message()).contains("值集不存在");
        });
    }

    @Test
    void mapping重复目标列定位到重复行路径() {
        when(mappingDefMapper.selectById(1L)).thenReturn(Optional.of(DEF));
        when(mappingItemMapper.selectByMappingId(1L)).thenReturn(List.of(
                item(10L, "amount", "SOURCE", null),
                item(11L, " amount", "SOURCE", null)));
        when(mappingDefService.validate(1L)).thenReturn(new MappingValidationResponse(false, List.of(
                new MappingValidationError(null, "amount", "TARGET_FIELD_DUPLICATED", "目标字段重复：amount"))));

        var result = service.validate("mapping_def", 1L);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anySatisfy(e -> {
            assertThat(e.path()).isEqualTo("mapping_item[1].targetField");
            assertThat(e.rule()).isEqualTo("RULE_VALIDATE_TARGET_FIELD_DUPLICATED");
        });
    }

    private static MappingItem item(Long id, String targetField, String valueMethod, Long valueSetId) {
        return new MappingItem(id, 1L, targetField, valueMethod,
                "SOURCE".equals(valueMethod) ? "pay_amount" : null,
                "CONSTANT".equals(valueMethod) ? "x" : null,
                valueSetId, null, null, 10, 0L, null, null);
    }
}
