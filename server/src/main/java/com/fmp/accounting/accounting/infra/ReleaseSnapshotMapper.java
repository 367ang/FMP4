package com.fmp.accounting.accounting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * rule_release 快照只读引用 Mapper（属主：rule；accounting 按批次固定 release_id 读取，红线 4）。
 *
 * <p>Java 依赖不引入 accounting → rule infra（ArchUnit「禁止跨模块直达他方 infra 层」），
 * SQL 层面只读快照内容（content_json/dependency_json），与 posting 的 ReversalMapper 同模式。
 */
@Mapper
public interface ReleaseSnapshotMapper {

    /**
     * 读取快照主内容（content_json 文本）。
     */
    String selectContentJson(@Param("releaseId") Long releaseId);

    /**
     * 读取快照依赖（dependency_json 文本；无依赖返回 null）。
     */
    String selectDependencyJson(@Param("releaseId") Long releaseId);
}
