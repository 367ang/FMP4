package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.AccountingRule;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * accounting_rule Mapper（属主：rule；P4-03BE）。
 */
@Mapper
public interface AccountingRuleMapper {

    /** 按分类查询全部规则（display_order、主键升序） */
    List<AccountingRule> selectByClassId(@Param("classId") Long classId);

    /** 按主键查询 */
    Optional<AccountingRule> selectById(@Param("id") Long id);

    /** 按分类与编码查询（分类内唯一） */
    Optional<AccountingRule> selectByClassIdAndCode(@Param("classId") Long classId,
                                                    @Param("code") String code);

    /** 按 requestId 查询（创建幂等重放判定） */
    Optional<AccountingRule> selectByRequestId(@Param("requestId") String requestId);

    /** 插入会计规则 */
    int insert(AccountingRule rule);

    /** 乐观锁更新 */
    int update(AccountingRule rule);

    /** 物理删除（service 层先删取值行） */
    int deleteById(@Param("id") Long id);

    /** 按分类删除全部规则（分类删除级联） */
    int deleteByClassId(@Param("classId") Long classId);

    /** 状态迁移 CAS（停用/恢复） */
    int updateStatus(@Param("id") Long id,
                     @Param("rowVersion") Long rowVersion,
                     @Param("fromStatus") String fromStatus,
                     @Param("toStatus") String toStatus);
}
