package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 值集只读服务（供数据引擎/会计引擎引用主数据）。
 *
 * <p>引擎模块（rule/accounting）经本服务读取值集，不直达 masterdata.infra
 * （ArchUnit 模块边界：他方 infra 是实现细节，仅属主模块可访问）。
 */
@Service
public class ValueSetReadService {

    private final ValueSetMapper valueSetMapper;
    private final ValueSetItemMapper valueSetItemMapper;

    public ValueSetReadService(ValueSetMapper valueSetMapper,
                               ValueSetItemMapper valueSetItemMapper) {
        this.valueSetMapper = valueSetMapper;
        this.valueSetItemMapper = valueSetItemMapper;
    }

    @Transactional(readOnly = true)
    public Optional<ValueSet> findById(Long id) {
        return valueSetMapper.selectById(id);
    }

    /**
     * 按编码查询值集（P3-07：接口字段行以 value_set.code 引用值集，发布前校验引用有效性）。
     */
    @Transactional(readOnly = true)
    public Optional<ValueSet> findByCode(String code) {
        return valueSetMapper.selectByCode(code);
    }

    @Transactional(readOnly = true)
    public List<ValueSetItem> listItems(Long valueSetId) {
        return valueSetItemMapper.selectByValueSetId(valueSetId);
    }

    @Transactional(readOnly = true)
    public Optional<ValueSetItem> findItem(Long valueSetId, String itemCode) {
        return valueSetItemMapper.selectByValueSetIdAndItemCode(valueSetId, itemCode);
    }
}
