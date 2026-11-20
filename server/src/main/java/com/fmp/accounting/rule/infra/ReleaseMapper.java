package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.Release;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * rule_release Mapper（属主：rule）。
 */
@Mapper
public interface ReleaseMapper {

    /**
     * 插入一条发布快照。
     *
     * @param release 快照（releaseId/createdAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(Release release);

    /**
     * 按配置线查询快照列表（只读），按版本号倒序（最新在前）。
     *
     * @param configType 配置类型
     * @param configId   配置对象业务主键
     * @return 该配置线的全部快照（可为空列表）
     */
    List<Release> selectByConfig(@Param("configType") String configType,
                                 @Param("configId") Long configId);

    /**
     * 按主键查询单条快照（只读；P3-W4-09 目标穿透按 target_record_history.rule_release_id
     * 回查快照版本号，经 {@code ReleaseSnapshotService.findByReleaseId} 服务访问，不直达本 Mapper）。
     *
     * @return 快照；不存在返回 {@code null}
     */
    Release selectById(@Param("releaseId") Long releaseId);

    /**
     * 查询某配置线已有最大版本号（冻结时计算下一个 {@code version_no} 用）。
     *
     * @return 最大版本号；该配置线尚无快照时为 {@code null}
     */
    Integer selectMaxVersionNo(@Param("configType") String configType,
                               @Param("configId") Long configId);
}
