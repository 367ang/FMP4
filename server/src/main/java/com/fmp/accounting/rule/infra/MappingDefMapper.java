package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.MappingDef;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * mapping_def Mapper（属主：rule）。
 */
@Mapper
public interface MappingDefMapper {

    /**
     * 分页查询（按编码/名称模糊，可选）。
     *
     * @param codeLike 编码模糊条件，{@code null} 表示不过滤
     * @param nameLike 名称模糊条件，{@code null} 表示不过滤
     * @param limit    每页条数
     * @param offset   偏移量
     * @return 当前页列表（按编码升序）
     */
    List<MappingDef> selectPage(@Param("codeLike") String codeLike,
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
     * 插入映射定义。
     *
     * @param def 映射定义（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(MappingDef def);

    /**
     * 按主键查询映射定义。
     */
    Optional<MappingDef> selectById(@Param("id") Long id);

    /**
     * 按编码查询（唯一，创建冲突判定）。
     */
    Optional<MappingDef> selectByCode(@Param("code") String code);

    /**
     * 按 requestId 查询（创建幂等重放判定）。
     */
    Optional<MappingDef> selectByRequestId(@Param("requestId") String requestId);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND row_version = ?}，
     * 影响行数为 0 表示版本冲突（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int update(MappingDef def);

    /**
     * 物理删除（service 层先删映射行再删头）。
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
