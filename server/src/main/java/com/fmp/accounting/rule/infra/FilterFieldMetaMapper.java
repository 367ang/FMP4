package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.FilterFieldMeta;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * filter_field_meta Mapper（属主：rule）。
 */
@Mapper
public interface FilterFieldMetaMapper {

    /**
     * 查询全部字段元数据（按主键升序），供前端元数据选择。
     */
    List<FilterFieldMeta> selectAll();

    /**
     * 按字段名查询（白名单校验）。
     */
    Optional<FilterFieldMeta> selectByFieldName(@Param("fieldName") String fieldName);
}
