package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.InterfaceVersion;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * interface_version Mapper（属主：ingestion）。
 *
 * <p>版本行不可变：仅插入与查询，无更新/删除。
 */
@Mapper
public interface InterfaceVersionMapper {

    /**
     * 插入一条发布版本。
     *
     * @param version 版本（id/createdAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(InterfaceVersion version);

    /**
     * 按接口查询全部发布版本，按版本号倒序（最新在前）。
     */
    List<InterfaceVersion> selectByInterfaceId(@Param("interfaceId") Long interfaceId);

    /**
     * 查询某接口已有最大版本号（发布时计算下一个 {@code version_no} 用）。
     *
     * @return 最大版本号；该接口尚无版本时为 {@code null}
     */
    Integer selectMaxVersionNo(@Param("interfaceId") Long interfaceId);
}
