package com.fmp.accounting.audit.infra;

import com.fmp.accounting.audit.domain.AuditLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * audit_log Mapper（追加式）。
 *
 * <p>红线：只允许追加。本接口仅提供 insert 与只读 select，
 * 不提供、也禁止新增 update/delete 方法。
 */
@Mapper
public interface AuditLogMapper {

    /**
     * 追加一条审计日志。
     *
     * @param log 日志实体（id/createdAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(AuditLog log);

    /**
     * 按对象查询日志（只读，供查询侧与测试验证留痕）。
     *
     * @param objectType 对象类型
     * @param objectId   对象 ID
     * @return 按 created_at 倒序的日志列表
     */
    List<AuditLog> selectByObject(@Param("objectType") String objectType,
                                  @Param("objectId") String objectId);

    /**
     * 按 requestId 查询日志（只读）。
     *
     * @param requestId 请求 ID
     * @return 日志列表
     */
    List<AuditLog> selectByRequestId(@Param("requestId") String requestId);
}
