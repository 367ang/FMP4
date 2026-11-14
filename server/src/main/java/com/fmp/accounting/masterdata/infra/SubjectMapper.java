package com.fmp.accounting.masterdata.infra;

import com.fmp.accounting.masterdata.domain.Subject;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * subject Mapper（属主：masterdata）。本票只读查询，不提供写方法。
 */
@Mapper
public interface SubjectMapper {

    /**
     * 查询全部科目（只读），按编码升序，供服务层组装科目树。
     */
    List<Subject> selectAll();

    /**
     * 按主键查询科目（只读）。
     */
    Optional<Subject> selectById(@Param("id") Long id);

    /**
     * 分页查询（按编码/名称模糊，可选）。
     *
     * @param code   编码模糊条件，{@code null} 表示不过滤
     * @param name   名称模糊条件，{@code null} 表示不过滤
     * @param limit  每页条数
     * @param offset 偏移量
     * @return 当前页列表（按编码升序）
     */
    List<Subject> selectPage(@Param("code") String code,
                             @Param("name") String name,
                             @Param("limit") int limit,
                             @Param("offset") int offset);

    /**
     * 统计总数（与 {@link #selectPage} 同条件）。
     */
    long count(@Param("code") String code, @Param("name") String name);
}
