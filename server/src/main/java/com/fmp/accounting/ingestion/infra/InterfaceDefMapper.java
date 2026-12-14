package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.InterfaceDef;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * interface_def Mapper（属主：ingestion）。
 */
@Mapper
public interface InterfaceDefMapper {

    /**
     * 分页查询（按编码/名称模糊，可选）。
     *
     * @param codeLike 编码模糊条件，{@code null} 表示不过滤
     * @param nameLike 名称模糊条件，{@code null} 表示不过滤
     * @param limit    每页条数
     * @param offset   偏移量
     * @return 当前页列表（按编码升序）
     */
    List<InterfaceDef> selectPage(@Param("codeLike") String codeLike,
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
     * 插入接口。
     *
     * @param interfaceDef 接口（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(InterfaceDef interfaceDef);

    /**
     * 按主键查询接口。
     */
    Optional<InterfaceDef> selectById(@Param("id") Long id);

    /**
     * 按编码查询（唯一，创建冲突判定）。
     */
    Optional<InterfaceDef> selectByCode(@Param("code") String code);

    /**
     * 按 requestId 查询（创建幂等重放判定）。
     */
    Optional<InterfaceDef> selectByRequestId(@Param("requestId") String requestId);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND row_version = ?}，
     * 影响行数为 0 表示版本冲突（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int update(InterfaceDef interfaceDef);

    /**
     * 状态迁移 CAS（P3-07 发布/解冻/停用，账务红线第 5 条）：
     * {@code WHERE id = ? AND row_version = ? AND status = ?}，成功则
     * {@code status} 迁移为目标状态且 {@code row_version + 1}。
     * 影响行数为 0 表示版本冲突或前置状态不符（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int updateStatus(@Param("id") Long id,
                     @Param("rowVersion") Long rowVersion,
                     @Param("fromStatus") String fromStatus,
                     @Param("toStatus") String toStatus);

    /**
     * 物理删除（service 层先删字段行再删头，引用约束在后续票补齐）。
     *
     * @return 影响行数（0 或 1）
     */
    int deleteById(@Param("id") Long id);
}
