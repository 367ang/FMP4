# 01: 接口头行定义 + 接口定义页

**What to build:** 管理员能维护接口头、行字段及业务唯一键，形成可发布的接口草稿；字段元数据供验证、数据规则和页面选择，不手输数据库列名。

**Blocked by:** 无（P3 内部）；阶段前置为 P2 M2 收口

**Status:** ready-for-agent

- [ ] `interface_def`/`interface_field_def` 迁移：头/行范围、字段类型、必输、长度、精度、枚举值集、业务唯一键顺序
- [ ] 接口草稿与头行字段 CRUD API；业务唯一键支持可配置组合字段并生成确定的 `source_record_key`
- [ ] 前端接口定义页；先更新 OpenAPI 契约并生成类型，不手写字段类型
- [ ] 创建/更新命令携带 `requestId`，状态更新带 `version`；错误响应保留 `code/details/traceId`
- [ ] 测试覆盖头行保存/读取、组合唯一键顺序、字段元数据与非法字段类型
