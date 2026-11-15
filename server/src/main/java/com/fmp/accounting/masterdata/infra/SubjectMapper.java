package com.fmp.accounting.masterdata.infra;

import com.fmp.accounting.masterdata.domain.Subject;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * subject Mapper（属主：masterdata）。P2-02 只读查询 + P2-06 新增/编辑 + P2-07 冻结/解冻/删除。
 */
@Mapper
public interface SubjectMapper {

    /**
     * 查询全部科目（只读），按编码升序，供服务层组装科目树。
     */
    List<Subject> selectAll();

    /**
     * 新增科目：主键由序列生成，插入后由 service 按编码重查，不回填。
     */
    int insert(Subject subject);

    /**
     * 乐观锁 CAS 更新（账务红线第 5 条）：{@code row_version} 前置匹配，
     * 成功则 {@code row_version + 1}；仅更新可改字段（名称/英文名/币种/状态/有效期/说明），
     * 编码/级别/属性/余额方向/上级不可改，不在 SET 中。
     */
    int update(Subject subject);

    /**
     * 按完整编码查询科目（只读，编码全局唯一）。
     */
    Optional<Subject> selectByCode(@Param("code") String code);

    /**
     * 按 requestId 查询（创建幂等重放判定）。
     */
    Optional<Subject> selectByRequestId(@Param("requestId") String requestId);

    /**
     * 名称+币种重复校验（PRD §4.2「名称+币种」重复不允许添加）：统计同名同币种科目数。
     *
     * @param excludeId 排除自身（更新时传当前主键，创建/导入时传 {@code null}）
     */
    long countByNameAndCurrency(@Param("name") String name,
                                @Param("currency") String currency,
                                @Param("excludeId") Long excludeId);

    /**
     * 按主键查询科目（只读）。
     */
    Optional<Subject> selectById(@Param("id") Long id);

    /**
     * 分页查询（按编码/名称模糊，可选）。
     *
     * @param code   编码模糊条件，{@code null} 表示不过滤
     * @param name   名称模糊条件，{@code null} 表示不过滤
     * @param limit  每页条数
     * @param offset 偏移量
     * @return 当前页列表（按编码升序）
     */
    List<Subject> selectPage(@Param("code") String code,
                             @Param("name") String name,
                             @Param("limit") int limit,
                             @Param("offset") int offset);

    /**
     * 统计总数（与 {@link #selectPage} 同条件）。
     */
    long count(@Param("code") String code, @Param("name") String name);

    /**
     * 冻结 CAS（P2-07，账务红线第 5 条）：{@code WHERE id = ? AND row_version = ? AND status = 'DRAFT'}，
     * 置 {@code status = 'FROZEN'} 且 {@code row_version + 1}。
     * 影响行数 0 表示已冻结/状态不允许冻结或版本冲突（由 service 转 409）。
     */
    int freeze(@Param("id") Long id, @Param("rowVersion") Long rowVersion);

    /**
     * 解冻 CAS（P2-07）：{@code WHERE id = ? AND row_version = ? AND status = 'FROZEN'}，
     * 置 {@code status = 'DRAFT'} 且 {@code row_version + 1}。
     * 影响行数 0 表示非冻结态或版本冲突（由 service 转 409）。
     */
    int unfreeze(@Param("id") Long id, @Param("rowVersion") Long rowVersion);

    /**
     * 统计子级科目数（删除前置校验：父级有子级不可删，PRD §4.2）。
     */
    long countChildren(@Param("id") Long id);

    /**
     * 物理删除（service 层先校验子级/冻结/引用/凭证约束再调用）。
     */
    int deleteById(@Param("id") Long id);
}
