package com.fmp.accounting.masterdata.infra;

import com.fmp.accounting.masterdata.domain.ValueSetItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * value_set_item Mapper（属主：masterdata）。
 */
@Mapper
public interface ValueSetItemMapper {

    /**
     * 按值集查询全部值项（按显示顺序、编码升序）。
     */
    List<ValueSetItem> selectByValueSetId(@Param("valueSetId") Long valueSetId);

    /**
     * 按主键查询值项。
     */
    Optional<ValueSetItem> selectById(@Param("id") Long id);

    /**
     * 按值集 + 值项编码查询（同值集内编码唯一）。
     */
    Optional<ValueSetItem> selectByValueSetIdAndItemCode(@Param("valueSetId") Long valueSetId,
                                                         @Param("itemCode") String itemCode);

    /**
     * 插入值项。
     *
     * @param item 值项（id/version/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(ValueSetItem item);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND value_set_id = ? AND version = ?}，
     * 影响行数为 0 表示版本冲突（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int update(ValueSetItem item);

    /**
     * 物理删除（P2-08 补齐引用约束前，service 层先校验值集/值项归属）。
     *
     * @return 影响行数（0 或 1）
     */
    int deleteById(@Param("id") Long id);

    /**
     * 按值集删除全部值项（P2-08：值集整体删除时级联，service 层先校验无引用）。
     *
     * @return 影响行数
     */
    int deleteByValueSetId(@Param("valueSetId") Long valueSetId);
}
