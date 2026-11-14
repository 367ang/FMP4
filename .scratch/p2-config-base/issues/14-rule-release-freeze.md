# 14: 冻结生成快照 + 解冻复制草稿

**What to build:** 对条件组/映射执行冻结，生成不可变 `rule_release`（内联依赖版本 + `content_hash`）；解冻复制为新草稿，`current_release_id` 切换，旧版本保留；运行时不得回查「当前最新」。

**Blocked by:** 02 科目表 + 列表/树查询 + 科目页；03 值集三类型 + 值项维护 + 值集页；04 凭证表头行结构维护 + 页面；05 条件组 AST 建模 + CRUD API；12 映射定义 CRUD + 页面

**Status:** ready-for-agent

- [ ] 冻结 API 生成不可变快照，内联依赖版本 + `content_hash`
- [ ] 解冻 API 复制新草稿，切换 `current_release_id`；旧版本保留可读
- [ ] 冻结后内容不可变（状态迁移 CAS）
- [ ] 测试覆盖冻结不可变、解冻复制、版本切换
