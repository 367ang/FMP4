package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.FilterCondition;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * filter_condition Mapper（属主：rule）。
 */
@Mapper
public interface FilterConditionMapper {

    /**
     * 按条件组查询全部叶子条件（按显示顺序、主键升序）。
     */
    List<FilterCondition> selectByGroupId(@Param("groupId") Long groupId);

    /**
     * 按主键查询条件。
     */
    Optional<FilterCondition> selectById(@Param("id") Long id);

    /**
     * 插入条件并返回带主键的完整行。
     *
     * <p>FilterCondition 为 record（无 setter），无法用 useGeneratedKeys 回填主键；
     * 又无自然业务键可重查，故用 PostgreSQL {@code INSERT ... RETURNING} 一次取回完整行。
     *
     * @param condition 条件（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 插入后的完整条件行
     */
    FilterCondition insert(FilterCondition condition);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND group_id = ? AND row_version = ?}，
     * 影响行数为 0 表示版本冲突（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int update(FilterCondition condition);

    /**
     * 按主键物理删除。
     *
     * @return 影响行数（0 或 1）
     */
    int deleteById(@Param("id") Long id);

    /**
     * 按条件组物理删除全部叶子条件（删除条件组时级联清理）。
     *
     * @return 影响行数
     */
    int deleteByGroupId(@Param("groupId") Long groupId);
}
