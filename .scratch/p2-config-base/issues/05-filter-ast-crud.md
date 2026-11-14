# 05: 条件组 AST 建模 + CRUD API

**What to build:** 管理员能创建条件组，条件以结构化 AST 存库（AND/OR 嵌套、类型化操作符），字段名经元数据选择、不接受手输列名，为数据规则与会计规则提供可复用的筛选构件。

**Blocked by:** 01 统一配置版本模型 + rule_release 表

**Status:** ready-for-agent

- [ ] `filter_group`/`filter_condition` 迁移承载结构化 AST（§7.3）
- [ ] 条件组 CRUD API；字段名经元数据校验，拒绝非白名单列名
- [ ] 测试覆盖嵌套结构保存/读取与非法字段拒绝
