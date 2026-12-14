package com.fmp.accounting.masterdata.infra;

import com.fmp.accounting.masterdata.domain.ValueSet;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * value_set Mapper（属主：masterdata）。
 */
@Mapper
public interface ValueSetMapper {

    /**
     * 分页查询（按编码模糊，可选）。
     *
     * @param codeLike 编码模糊条件，{@code null} 表示不过滤
     * @param sortField 排序字段白名单值（ADR-0010，Controller 已校验），{@code null} 表示端点默认编码序；
     *                  mapper XML 以 {@code <choose>} 映射到固定列名，非法值落入默认分支（失败安全）
     * @param sortOrder 排序方向 asc/desc，仅 sortField 存在时非空
     * @param limit    每页条数
     * @param offset   偏移量
     * @return 当前页列表（按编码排序）
     */
    List<ValueSet> selectPage(@Param("codeLike") String codeLike,
                              @Param("sortField") String sortField,
                              @Param("sortOrder") String sortOrder,
                              @Param("limit") int limit,
                              @Param("offset") int offset);

    /**
     * 统计总数（与 {@link #selectPage} 同条件）。
     */
    long count(@Param("codeLike") String codeLike);

    /**
     * 插入值集。
     *
     * @param valueSet 值集（id/version/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(ValueSet valueSet);

    /**
     * 按 requestId 查询（创建幂等重放判定）。
     */
    Optional<ValueSet> selectByRequestId(@Param("requestId") String requestId);

    /**
     * 按编码查询（唯一）。
     */
    Optional<ValueSet> selectByCode(@Param("code") String code);

    /**
     * 按主键查询值集（值项维护前置校验）。
     */
    Optional<ValueSet> selectById(@Param("id") Long id);

    /**
     * 停用 CAS（P2-08）：{@code WHERE id = ? AND version = ? AND effective_to IS NULL}，
     * 将 {@code effective_to} 置为当日并 {@code version + 1}。
     * 影响行数 0 表示已停用或版本冲突（由 service 转 409）。
     */
    int disable(@Param("id") Long id,
                @Param("version") Integer version,
                @Param("disableDate") LocalDate disableDate);

    /**
     * 启用 CAS（P2-08）：{@code WHERE id = ? AND version = ? AND effective_to IS NOT NULL}，
     * 清空 {@code effective_to} 并 {@code version + 1}。
     * 影响行数 0 表示未停用或版本冲突（由 service 转 409）。
     */
    int enable(@Param("id") Long id,
               @Param("version") Integer version);

    /**
     * 物理删除（service 层先校验无引用再调用）。
     */
    int deleteById(@Param("id") Long id);
}
