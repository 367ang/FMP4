package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.FilterGroup;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * filter_group Mapper（属主：rule）。
 */
@Mapper
public interface FilterGroupMapper {

    /**
     * 分页查询（按编码/名称模糊，可选）。
     *
     * @param codeLike 编码模糊条件，{@code null} 表示不过滤
     * @param nameLike 名称模糊条件，{@code null} 表示不过滤
     * @param limit    每页条数
     * @param offset   偏移量
     * @return 当前页列表（按编码升序）
     */
    List<FilterGroup> selectPage(@Param("codeLike") String codeLike,
                                 @Param("nameLike") String nameLike,
                                 @Param("sortField") String sortField,
                                 @Param("sortOrder") String sortOrder,
                                 @Param("limit") int limit,
                                 @Param("offset") int offset);

    /**
     * 统计总数（与 {@link #selectPage} 同条件）。
     */
    long count(@Param("codeLike") String codeLike, @Param("nameLike") String nameLike);

    /**
     * 插入条件组。
     *
     * @param group 条件组（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(FilterGroup group);

    /**
     * 按主键查询条件组。
     */
    Optional<FilterGroup> selectById(@Param("id") Long id);

    /**
     * 按编码查询（唯一，创建冲突判定）。
     */
    Optional<FilterGroup> selectByCode(@Param("code") String code);

    /**
     * 按 requestId 查询（创建幂等重放判定）。
     */
    Optional<FilterGroup> selectByRequestId(@Param("requestId") String requestId);

    /**
     * 统计某父条件组下的直接子组数量（删除保护：有子组不可删除）。
     */
    long countChildren(@Param("parentGroupId") Long parentGroupId);

    /**
     * 按父条件组查询直接子组（按主键升序），供冻结时构建完整 AST 快照树。
     */
    List<FilterGroup> selectByParentGroupId(@Param("parentGroupId") Long parentGroupId);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND row_version = ?}，
     * 影响行数为 0 表示版本冲突（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int update(FilterGroup group);

    /**
     * 物理删除（service 层先删叶子条件再删头；有子组时由 service 前置拒绝）。
     *
     * @return 影响行数（0 或 1）
     */
    int deleteById(@Param("id") Long id);

    /**
     * 状态迁移 CAS（冻结/解冻）：{@code WHERE id = ? AND status = ? AND row_version = ?}，
     * 成功则 {@code status = toStatus} 且 {@code row_version + 1}。
     * 影响行数 0 表示前置状态或版本不匹配（账务红线第 5 条，由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int updateStatus(@Param("id") Long id,
                     @Param("rowVersion") Long rowVersion,
                     @Param("fromStatus") String fromStatus,
                     @Param("toStatus") String toStatus);
}
