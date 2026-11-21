package com.fmp.accounting.rule.infra;

import com.fmp.accounting.rule.domain.SubEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * sub_event Mapper（属主：rule；P4-02BE）。子事件随事件整体冻结，无独立状态。
 */
@Mapper
public interface SubEventMapper {

    /**
     * 按所属事件查询全部子事件（显示顺序、主键升序）。
     */
    List<SubEvent> selectByEventId(@Param("eventId") Long eventId);

    /**
     * 按主键查询子事件。
     */
    Optional<SubEvent> selectById(@Param("id") Long id);

    /**
     * 插入子事件（id/rowVersion/createdAt/updatedAt 由数据库生成）。
     */
    int insert(SubEvent subEvent);

    /**
     * 乐观锁更新（名称唯一由数据库兜底，冲突由 service 转 409）。
     */
    int update(SubEvent subEvent);

    /**
     * 物理删除（仅所属事件 DRAFT 时由 service 允许）。
     */
    int deleteById(@Param("id") Long id);

    /**
     * 删除事件下全部子事件（事件删除前置）。
     */
    int deleteByEventId(@Param("eventId") Long eventId);
}
