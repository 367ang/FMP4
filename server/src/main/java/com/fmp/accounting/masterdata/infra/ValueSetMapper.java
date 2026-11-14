package com.fmp.accounting.masterdata.infra;

import com.fmp.accounting.masterdata.domain.ValueSet;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * value_set Mapper（属主：masterdata）。
 */
@Mapper
public interface ValueSetMapper {

    /**
     * 分页查询（按编码模糊，可选）。
     *
     * @param codeLike 编码模糊条件，{@code null} 表示不过滤
     * @param limit    每页条数
     * @param offset   偏移量
     * @return 当前页列表（按编码排序）
     */
    List<ValueSet> selectPage(@Param("codeLike") String codeLike,
                              @Param("limit") int limit,
                              @Param("offset") int offset);

    /**
     * 统计总数（与 {@link #selectPage} 同条件）。
     */
    long count(@Param("codeLike") String codeLike);

    /**
     * 插入值集。
     *
     * @param valueSet 值集（id/version/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(ValueSet valueSet);

    /**
     * 按 requestId 查询（创建幂等重放判定）。
     */
    Optional<ValueSet> selectByRequestId(@Param("requestId") String requestId);

    /**
     * 按编码查询（唯一）。
     */
    Optional<ValueSet> selectByCode(@Param("code") String code);

    /**
     * 按主键查询值集（值项维护前置校验）。
     */
    Optional<ValueSet> selectById(@Param("id") Long id);
}
