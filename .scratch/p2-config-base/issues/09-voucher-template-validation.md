# 09: 凭证表校验与有效期

**What to build:** 凭证表保存时校验字段必输、类型、长度、精度相容；有效期 `[effective_from, effective_to)` 合法性校验（from <= to，空 to=长期有效）。

> 口径修正（2026-11-14）：P2 配置对象为「单表 + code 全局唯一 + status + rule_release 快照承载历史」，同 code 仅一行当前版本，不存在同 code 多版本并存。故「有效期重叠」不接业务路径，降级为纯函数 `isPeriodOverlap` 防御工具 + 单测。

**Blocked by:** 04 凭证表头行结构维护 + 页面

**Status:** ready-for-agent

- [ ] 字段必输/类型/长度/精度校验 API，返回完整错误明细
- [ ] 有效期合法性校验：effective_from <= effective_to，空 effective_to=长期有效
- [ ] 纯函数 isPeriodOverlap 周期重叠判定 + 单测（防御逻辑，不接业务路径）
- [ ] 测试覆盖校验与有效期边界
