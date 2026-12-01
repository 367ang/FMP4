package com.fmp.accounting.posting.infra;

import com.fmp.accounting.posting.domain.EntryLine;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * entry_line Mapper（属主：posting）。
 */
@Mapper
public interface EntryLineMapper {

    /**
     * 批量插入分录（主键由序列生成，不回填；金额符号与来源完整由行级触发器兜底校验）。
     *
     * @return 影响行数
     */
    int insertBatch(@Param("lines") List<EntryLine> lines);

    /**
     * 按凭证查询全部分录（行号升序）。
     */
    List<EntryLine> selectByVoucherId(@Param("voucherId") Long voucherId);

    /** 单张凭证分录计数（导出上限校验用） */
    long countByVoucherId(@Param("voucherId") Long voucherId);

    /**
     * 删除凭证全部分录（P4-11 手工凭证编辑重提：同事务删旧插新；
     * 延迟平衡触发器以事务提交时状态校验，删除中间态不误报）。
     */
    int deleteByVoucherId(@Param("voucherId") Long voucherId);
}
