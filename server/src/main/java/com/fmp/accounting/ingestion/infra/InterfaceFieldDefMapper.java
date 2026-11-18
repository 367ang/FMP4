package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * interface_field_def Mapper（属主：ingestion）。
 */
@Mapper
public interface InterfaceFieldDefMapper {

    /**
     * 按接口查询全部字段行（按显示顺序、字段编码升序）。
     */
    List<InterfaceFieldDef> selectByInterfaceId(@Param("interfaceId") Long interfaceId);

    /**
     * 按主键查询字段行。
     */
    Optional<InterfaceFieldDef> selectById(@Param("id") Long id);

    /**
     * 按接口 + 字段编码查询（同接口内 fieldCode 唯一）。
     */
    Optional<InterfaceFieldDef> selectByInterfaceIdAndFieldCode(@Param("interfaceId") Long interfaceId,
                                                                @Param("fieldCode") String fieldCode);

    /**
     * 插入字段行。
     *
     * @param field 字段行（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(InterfaceFieldDef field);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND interface_id = ? AND row_version = ?}，
     * 影响行数为 0 表示版本冲突（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int update(InterfaceFieldDef field);

    /**
     * 按主键删除字段行。
     *
     * @return 影响行数（0 或 1）
     */
    int deleteById(@Param("id") Long id);

    /**
     * 按接口删除全部字段行（删除接口头时级联清理行）。
     *
     * @return 影响行数
     */
    int deleteByInterfaceId(@Param("interfaceId") Long interfaceId);
}
