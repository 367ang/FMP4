# 04: 凭证表头行结构维护 + 页面

**What to build:** 管理员能定义凭证表（`voucher_template`）及其字段行（类型、必输、长度、精度、汇总方式、反冲标识），为后续事件分类绑定与分录规则提供凭证结构。

**Blocked by:** 01 统一配置版本模型 + rule_release 表

**Status:** ready-for-agent

- [ ] `voucher_template`/`voucher_template_field` 迁移（字段类型、必输、长度、精度、汇总方式、反冲标识）
- [ ] 头行结构 CRUD API
- [ ] 前端凭证表编辑页
- [ ] 测试覆盖字段属性保存/读取
