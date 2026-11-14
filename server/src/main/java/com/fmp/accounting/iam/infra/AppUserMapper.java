package com.fmp.accounting.iam.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 用户查询 Mapper（iam 表所有权：app_user / app_user_role）。
 */
@Mapper
public interface AppUserMapper {

    /** 按用户名查用户基本行；不存在返回 null。 */
    AppUserRow findRowByUsername(@Param("username") String username);

    /** 按用户 ID 查角色编码列表。 */
    List<String> findRoleCodes(@Param("userId") Long userId);
}
