# 01: 统一配置版本模型 + rule_release 表（prefactor）

**What to build:** 建立所有配置对象共享的版本状态模型（`DRAFT`/`FROZEN`/`DISABLED`）与 `rule_release` 快照表，使后续科目、值集、凭证表、条件组、映射建表时遵循统一的版本列约定，冻结时能把可执行内容打包为不可变快照。

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] Flyway 迁移新增 `rule_release` 表：`release_id`、`config_type`、`config_id`、`version_no`、`content_json`、`content_hash`、依赖版本、有效期、操作人、时间（§5.2）
- [ ] 配置状态枚举 `DRAFT`/`FROZEN`/`DISABLED` 定义与 §5.2 一致，供各配置对象复用
- [ ] `mvn verify` 通过；迁移在空库可执行
