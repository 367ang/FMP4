package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.AccountingClass;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * accounting_class Mapper（属主：rule；P4-03BE）。
 */
@Mapper
public interface AccountingClassMapper {

    /** 分页查询（按编码/名称模糊，可选） */
    List<AccountingClass> selectPage(@Param("codeLike") String codeLike,
                                     @Param("nameLike") String nameLike,
                                     @Param("sortField") String sortField,
                                     @Param("sortOrder") String sortOrder,
                                     @Param("limit") int limit,
                                     @Param("offset") int offset);

    /** 统计总数（与 {@link #selectPage} 同条件） */
    long count(@Param("codeLike") String codeLike, @Param("nameLike") String nameLike);

    /** 插入会计分类 */
    int insert(AccountingClass accountingClass);

    /** 按主键查询 */
    Optional<AccountingClass> selectById(@Param("id") Long id);

    /** 按编码查询（全局唯一，创建冲突判定） */
    Optional<AccountingClass> selectByCode(@Param("code") String code);

    /** 按 requestId 查询（创建幂等重放判定） */
    Optional<AccountingClass> selectByRequestId(@Param("requestId") String requestId);

    /** 按所属事件查询全部分类（事件级快照打包；按编码升序） */
    List<AccountingClass> selectByEventId(@Param("eventId") Long eventId);

    /** 按子事件查询分类（场景命中判定用） */
    List<AccountingClass> selectBySubEventId(@Param("subEventId") Long subEventId);

    /** 乐观锁更新：绑定身份（accounting_event_id/sub_event_id/voucher_template_id）不在 SET 中 */
    int update(AccountingClass accountingClass);

    /** 物理删除（service 层级联删规则与取值行） */
    int deleteById(@Param("id") Long id);

    /** 状态迁移 CAS（停用/恢复）：前置状态 + row_version 双条件 */
    int updateStatus(@Param("id") Long id,
                     @Param("rowVersion") Long rowVersion,
                     @Param("fromStatus") String fromStatus,
                     @Param("toStatus") String toStatus);
}
