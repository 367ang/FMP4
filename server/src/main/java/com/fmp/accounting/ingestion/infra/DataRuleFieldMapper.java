package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.DataRuleField;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * data_rule_field Mapper（属主：ingestion）。
 */
@Mapper
public interface DataRuleFieldMapper {

    /**
     * 插入字段行。
     *
     * @param field 字段行（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(DataRuleField field);

    /**
     * 按主键查询字段行。
     */
    Optional<DataRuleField> selectById(@Param("id") Long id);

    /**
     * 按数据规则查全部字段行（按显示顺序、目标字段升序，确定可复现）。
     */
    List<DataRuleField> selectByRuleId(@Param("dataRuleId") Long dataRuleId);

    /**
     * 按目标字段查询（同规则内唯一，创建冲突判定）。
     */
    Optional<DataRuleField> selectByRuleIdAndTargetField(@Param("dataRuleId") Long dataRuleId,
                                                         @Param("targetField") String targetField);

    /**
     * 按来源字段编码查询 SOURCE_FIELD 行（来源字段编码同规则内唯一，冲突判定）。
     */
    Optional<DataRuleField> selectByRuleIdAndSourceField(@Param("dataRuleId") Long dataRuleId,
                                                         @Param("sourceFieldCode") String sourceFieldCode);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND row_version = ?}，影响行数为 0 表示版本冲突。
     *
     * @return 影响行数（0 或 1）
     */
    int update(DataRuleField field);

    /**
     * 物理删除字段行。
     *
     * @return 影响行数（0 或 1）
     */
    int deleteById(@Param("id") Long id);

    /**
     * 删除规则的全部字段行（删头前置）。
     *
     * @return 影响行数
     */
    int deleteByRuleId(@Param("dataRuleId") Long dataRuleId);
}
