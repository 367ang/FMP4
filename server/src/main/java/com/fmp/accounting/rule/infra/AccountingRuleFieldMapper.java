package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.AccountingRuleField;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * accounting_rule_field Mapper（属主：rule；P4-03BE）。
 */
@Mapper
public interface AccountingRuleFieldMapper {

    /** 按规则查询全部取值行（concat_order、主键升序） */
    List<AccountingRuleField> selectByRuleId(@Param("ruleId") Long ruleId);

    /** 按主键查询 */
    Optional<AccountingRuleField> selectById(@Param("id") Long id);

    /** 插入取值行 */
    int insert(AccountingRuleField field);

    /** 乐观锁更新 */
    int update(AccountingRuleField field);

    /** 物理删除（限定所属规则；P5-08 修复：XML 引用 accountingRuleId 参数而接口缺参，删行必失败） */
    int deleteById(@Param("id") Long id, @Param("accountingRuleId") Long accountingRuleId);

    /** 按规则删除全部取值行（规则删除级联） */
    int deleteByRuleId(@Param("ruleId") Long ruleId);
}
