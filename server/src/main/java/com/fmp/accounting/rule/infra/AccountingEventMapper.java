package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.AccountingEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * accounting_event Mapper（属主：rule；P4-02BE）。
 */
@Mapper
public interface AccountingEventMapper {

    /**
     * 分页查询（按编码/名称模糊，可选）。
     */
    List<AccountingEvent> selectPage(@Param("codeLike") String codeLike,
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
     * 插入会计事件（id/rowVersion/createdAt/updatedAt 由数据库生成）。
     */
    int insert(AccountingEvent event);

    /**
     * 按主键查询会计事件。
     */
    Optional<AccountingEvent> selectById(@Param("id") Long id);

    /**
     * 按编码查询（唯一，创建冲突判定）。
     */
    Optional<AccountingEvent> selectByCode(@Param("code") String code);

    /**
     * 按 requestId 查询（创建幂等重放判定）。
     */
    Optional<AccountingEvent> selectByRequestId(@Param("requestId") String requestId);

    /**
     * 按事件来源查询全部事件（一对一绑定校验：同一来源仅一个事件）。
     */
    List<AccountingEvent> selectByEventSourceId(@Param("eventSourceId") Long eventSourceId);

    /**
     * 按正向事件引用查询冲销事件（正向事件删除保护）。
     */
    List<AccountingEvent> selectByForwardEventId(@Param("forwardEventId") Long forwardEventId);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND row_version = ?}，影响行数为 0 表示版本冲突。
     * event_source_id 为绑定身份不在 SET 中；status 仅由 freeze/unfreeze 变更。
     */
    int update(AccountingEvent event);

    /**
     * 物理删除（service 层先删子事件；仅 DRAFT 且未被冲销事件引用时允许）。
     */
    int deleteById(@Param("id") Long id);

    /**
     * 状态迁移 CAS（冻结/解冻）：前置状态 + row_version 双条件，成功则 row_version + 1
     * （账务红线第 5 条，由 service 转 409）。
     */
    int updateStatus(@Param("id") Long id,
                     @Param("rowVersion") Long rowVersion,
                     @Param("fromStatus") String fromStatus,
                     @Param("toStatus") String toStatus);
}
