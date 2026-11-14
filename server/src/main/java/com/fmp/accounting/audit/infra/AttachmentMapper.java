package com.fmp.accounting.audit.infra;

import com.fmp.accounting.audit.domain.Attachment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 附件元数据 Mapper（audit 模块表属主）。
 */
@Mapper
public interface AttachmentMapper {

    int insert(Attachment attachment);

    Attachment findById(@Param("id") Long id);

    long count();
}
