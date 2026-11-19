package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.infra.FilterFieldMetaMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 字段元数据只读服务（P3-06：供数据引擎引用 rule 字段白名单）。
 *
 * <p>引擎模块（ingestion 数据规则）经本服务读取 {@code filter_field_meta}
 * 目标字段元数据（候选与类型校验），不直达 rule.infra
 * （ArchUnit 模块边界：他方 infra 是实现细节，仅属主模块可访问），
 * 与 {@link com.fmp.accounting.masterdata.service.ValueSetReadService} 先例同款模式。
 */
@Service
public class FilterFieldMetaReadService {

    private final FilterFieldMetaMapper filterFieldMetaMapper;

    public FilterFieldMetaReadService(FilterFieldMetaMapper filterFieldMetaMapper) {
        this.filterFieldMetaMapper = filterFieldMetaMapper;
    }

    /**
     * 查询全部字段元数据（按主键升序），供目标字段候选与发布依赖打包。
     */
    @Transactional(readOnly = true)
    public List<FilterFieldMeta> listAll() {
        return filterFieldMetaMapper.selectAll();
    }

    /**
     * 按字段名查询（目标字段白名单校验）。
     */
    @Transactional(readOnly = true)
    public Optional<FilterFieldMeta> findByFieldName(String fieldName) {
        return filterFieldMetaMapper.selectByFieldName(fieldName);
    }
}
