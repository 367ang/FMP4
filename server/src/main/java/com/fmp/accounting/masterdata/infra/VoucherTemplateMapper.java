package com.fmp.accounting.masterdata.infra;

import com.fmp.accounting.masterdata.domain.VoucherTemplate;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * voucher_template Mapper（属主：masterdata）。
 */
@Mapper
public interface VoucherTemplateMapper {

    /**
     * 分页查询（按编码/名称模糊，可选）。
     *
     * @param codeLike 编码模糊条件，{@code null} 表示不过滤
     * @param nameLike 名称模糊条件，{@code null} 表示不过滤
     * @param sortField 排序字段白名单值（ADR-0010，Controller 已校验），{@code null} 表示端点默认编码序；
     *                  mapper XML 以 {@code <choose>} 映射到固定列名，非法值落入默认分支（失败安全）
     * @param sortOrder 排序方向 asc/desc，仅 sortField 存在时非空
     * @param limit    每页条数
     * @param offset   偏移量
     * @return 当前页列表（按编码升序）
     */
    List<VoucherTemplate> selectPage(@Param("codeLike") String codeLike,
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
     * 插入凭证表。
     *
     * @param template 凭证表（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(VoucherTemplate template);

    /**
     * 按主键查询凭证表。
     */
    Optional<VoucherTemplate> selectById(@Param("id") Long id);

    /**
     * 按编码查询（唯一，创建冲突判定）。
     */
    Optional<VoucherTemplate> selectByCode(@Param("code") String code);

    /**
     * 按 requestId 查询（创建幂等重放判定）。
     */
    Optional<VoucherTemplate> selectByRequestId(@Param("requestId") String requestId);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND row_version = ?}，
     * 影响行数为 0 表示版本冲突（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int update(VoucherTemplate template);

    /**
     * 物理删除（service 层先删字段行再删头，引用约束在 P2 后续补齐）。
     *
     * @return 影响行数（0 或 1）
     */
    int deleteById(@Param("id") Long id);

    /**
     * 冻结 CAS（P2-04 补交付/M4 收口）：前置 status='DRAFT' + row_version 条件更新，
     * 成功后 FROZEN 且 row_version + 1（账务红线第 5 条；冻结后手工凭证方可引用）。
     *
     * @return 影响行数（0 表示版本冲突或非法状态迁移，service 转 409）
     */
    int freeze(@Param("id") Long id, @Param("rowVersion") Long rowVersion);
}
