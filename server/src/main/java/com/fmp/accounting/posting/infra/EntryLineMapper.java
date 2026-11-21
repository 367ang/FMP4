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
}
