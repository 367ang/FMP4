# 09: 凭证表校验与有效期

**What to build:** 凭证表保存时校验字段必输、类型、长度、精度相容；有效期 `[effective_from, effective_to)` 重叠检查生效。

**Blocked by:** 04 凭证表头行结构维护 + 页面

**Status:** ready-for-agent

- [ ] 字段必输/类型/长度/精度校验 API，返回完整错误明细
- [ ] 有效期重叠校验（同一配置线）
- [ ] 测试覆盖校验与有效期边界
