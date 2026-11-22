package com.fmp.accounting.audit.infra;

import com.fmp.accounting.audit.domain.Attachment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 附件元数据 Mapper（audit 模块表属主）。
 */
@Mapper
public interface AttachmentMapper {

    int insert(Attachment attachment);

    Attachment findById(@Param("id") Long id);

    long count();

    /**
     * 确认临时附件并绑定业务对象（P4-11：随业务事务同一提交，状态 PENDING → CONFIRMED）。
     *
     * @return 确认行数（0 表示存在非 PENDING 附件，调用方终止）
     */
    int confirm(@Param("ids") List<Long> ids,
                @Param("objectType") String objectType,
                @Param("objectId") String objectId);

    /**
     * 查询超时未确认的临时附件（定时清理扫描，P4-11）。
     */
    List<Attachment> findPendingBefore(@Param("before") java.time.OffsetDateTime before);

    /**
     * 更新附件状态（临时上传落 PENDING）。
     */
    int updateStatus(@Param("id") Long id, @Param("status") String status);

    /**
     * 按业务对象查询附件列表（P4-12 手工凭证详情回显：id/文件名/大小足够）。
     */
    List<Attachment> selectByObject(@Param("objectType") String objectType,
                                    @Param("objectId") String objectId);

    /**
     * 删除临时附件元数据（对象存储内容由服务层先行删除）。
     */
    int deleteById(@Param("id") Long id);
}
