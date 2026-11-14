package com.fmp.accounting.masterdata.infra;

import com.fmp.accounting.masterdata.domain.VoucherTemplateField;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * voucher_template_field Mapper（属主：masterdata）。
 */
@Mapper
public interface VoucherTemplateFieldMapper {

    /**
     * 按凭证表查询全部字段行（按显示顺序、字段编码升序）。
     */
    List<VoucherTemplateField> selectByTemplateId(@Param("templateId") Long templateId);

    /**
     * 按主键查询字段行。
     */
    Optional<VoucherTemplateField> selectById(@Param("id") Long id);

    /**
     * 按凭证表 + 字段编码查询（同凭证表内 fieldCode 唯一）。
     */
    Optional<VoucherTemplateField> selectByTemplateIdAndFieldCode(@Param("templateId") Long templateId,
                                                                   @Param("fieldCode") String fieldCode);

    /**
     * 插入字段行。
     *
     * @param field 字段行（id/rowVersion/createdAt/updatedAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(VoucherTemplateField field);

    /**
     * 乐观锁更新：{@code WHERE id = ? AND template_id = ? AND row_version = ?}，
     * 影响行数为 0 表示版本冲突（由 service 转 409）。
     *
     * @return 影响行数（0 或 1）
     */
    int update(VoucherTemplateField field);

    /**
     * 按主键删除字段行。
     *
     * @return 影响行数（0 或 1）
     */
    int deleteById(@Param("id") Long id);

    /**
     * 按凭证表删除全部字段行（删除凭证表头时级联清理行）。
     *
     * @return 影响行数
     */
    int deleteByTemplateId(@Param("templateId") Long templateId);
}
