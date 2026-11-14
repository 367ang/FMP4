package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.MappingItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * mapping_item Mapper（属主：rule）。
 */
@Mapper
public interface MappingItemMapper {

    /**
     * 按映射查询全部映射行（按显示顺序、主键升序）。
     */
    List<MappingItem> selectByMappingId(@Param("mappingId") Long mappingId);

    /**
     * 按主键查询映射行。
     */
    Optional<MappingItem> selectById(@Param("id") Long id);

    /**
     * 插入映射行并返回带主键的完整行。
     *
     * <p>MappingItem 为 record（无 setter），无法用 useGeneratedKeys 回填主键；
     * 又无自然业务键可重查，故用 PostgreSQL {@code INSERT ... RETURNING} 一次取回完整行。
     *
     * @param item 映射行（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 插入后的完整映射行
     */
    MappingItem insert(MappingItem item);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND mapping_id = ? AND row_version = ?}，
     * 影响行数为 0 表示版本冲突（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int update(MappingItem item);

    /**
     * 按主键物理删除。
     *
     * @return 影响行数（0 或 1）
     */
    int deleteById(@Param("id") Long id);

    /**
     * 按映射物理删除全部映射行（删除映射定义时级联清理）。
     *
     * @return 影响行数
     */
    int deleteByMappingId(@Param("mappingId") Long mappingId);
}
