# 02: 导出与统一交互公共件（prefactor）

**What to build:** 两层公共件，本包不接入任何页面。后端：`shared` 的流式 xlsx 写入件——列定义 + 行迭代器 → 输出流（SXSSF 滑动窗口），公式前缀（`=` `+` `-` `@`）转义，行数上限辅助，单测读回校验。前端：下载钩子——按响应类型分流（JSON → 统一错误体 + `traceId`；否则保存文件，文件名取 `Content-Disposition`）；「查询/重置/导出」工具条 + URL 条件同步；两种日期选择（列表 ≤31 天 / 报表月范围 ≤12 个连续月）；默认整月。

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] 后端引入 POI（`poi-ooxml`），OWASP 依赖检查无高危
- [ ] xlsx 写入件单测：多行读回一致、公式前缀转义、超限异常可映射为 `422`
- [ ] 下载钩子组件测试：blob 保存、JSON 错误体展示 `traceId`、文件名解析
- [ ] 工具条 / 日期选择组件测试：查询重置、整月默认、范围上限校验、URL 同步
- [ ] ArchUnit 与包结构测试通过（公共件落在 `shared` 允许的层）
