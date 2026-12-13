package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.DataRule;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * data_rule Mapper（属主：ingestion）。
 */
@Mapper
public interface DataRuleMapper {

    /**
     * 分页查询（按编码/名称模糊，可选）。
     *
     * @param codeLike 编码模糊条件，{@code null} 表示不过滤
     * @param nameLike 名称模糊条件，{@code null} 表示不过滤
     * @param limit    每页条数
     * @param offset   偏移量
     * @return 当前页列表（按编码升序）
     */
    List<DataRule> selectPage(@Param("codeLike") String codeLike,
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
     * 插入数据规则。
     *
     * @param dataRule 数据规则（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(DataRule dataRule);

    /**
     * 按主键查询数据规则。
     */
    Optional<DataRule> selectById(@Param("id") Long id);

    /**
     * 按编码查询（唯一，创建冲突判定）。
     */
    Optional<DataRule> selectByCode(@Param("code") String code);

    /**
     * 统计绑定指定接口的数据规则数（P3-06：接口删除保护，被绑定接口不可删除）。
     */
    long countByInterfaceId(@Param("interfaceId") Long interfaceId);

    /**
     * 按绑定接口查询全部 FROZEN（已发布）数据规则（P3-07 目标同步批：版本固定取数），
     * 按主键升序（执行顺序确定性）。仅查头清单（status/绑定身份），执行材料一律取发布快照，
     * 运行时不回查字段行草稿（账务红线第 4 条）。
     */
    List<DataRule> selectFrozenByInterfaceId(@Param("interfaceId") Long interfaceId);

    /**
     * 按 requestId 查询（创建幂等重放判定）。
     */
    Optional<DataRule> selectByRequestId(@Param("requestId") String requestId);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND row_version = ?}。
     * 绑定身份列（interface_id/target_type）不在本语句 SET 中（一经创建不可变）；
     * status 仅由 {@link #updateStatus} 专用 CAS 变更。
     * 影响行数为 0 表示版本冲突（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int update(DataRule dataRule);

    /**
     * 状态迁移 CAS（发布/解冻/停用，账务红线第 5 条）：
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
     * 物理删除（service 层先删字段行再删头；有发布版本历史时拒绝删除）。
     *
     * @return 影响行数（0 或 1）
     */
    int deleteById(@Param("id") Long id);
}
