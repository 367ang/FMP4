package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.EventSource;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * event_source Mapper（属主：rule；P4-01BE）。
 */
@Mapper
public interface EventSourceMapper {

    /**
     * 分页查询（按编码/名称模糊，可选）。
     *
     * @param codeLike 编码模糊条件，{@code null} 表示不过滤
     * @param nameLike 名称模糊条件，{@code null} 表示不过滤
     * @param limit    每页条数
     * @param offset   偏移量
     * @return 当前页列表（按编码升序）
     */
    List<EventSource> selectPage(@Param("codeLike") String codeLike,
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
     * 插入事件来源。
     *
     * @param source 事件来源（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(EventSource source);

    /**
     * 按主键查询事件来源。
     */
    Optional<EventSource> selectById(@Param("id") Long id);

    /**
     * 按编码查询（唯一，创建冲突判定）。
     */
    Optional<EventSource> selectByCode(@Param("code") String code);

    /**
     * 按 requestId 查询（创建幂等重放判定）。
     */
    Optional<EventSource> selectByRequestId(@Param("requestId") String requestId);

    /**
     * 按基准目标类型查询全部来源（会计事件引用校验/目标类型维度检索）。
     */
    List<EventSource> selectByTargetType(@Param("targetType") String targetType);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND row_version = ?}，影响行数为 0 表示版本冲突
     * （由 service 转 409）。绑定身份（source_mode/target_type/base_view）不在 SET 中
     * （一经创建不可变）；status 仅由 freeze/unfreeze 变更。
     *
     * @return 影响行数（0 或 1）
     */
    int update(EventSource source);

    /**
     * 物理删除（仅 DRAFT 且未被会计事件引用时由 service 前置允许）。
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
