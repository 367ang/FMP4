# 02: 导出与统一交互公共件（prefactor）

**What to build:** 两层公共件，本包不接入任何页面。后端：`shared` 的流式 xlsx 写入件——列定义 + 行迭代器 → 输出流（SXSSF 滑动窗口），公式前缀（`=` `+` `-` `@`）转义，行数上限辅助，单测读回校验。前端：下载钩子——按响应类型分流（JSON → 统一错误体 + `traceId`；否则保存文件，文件名取 `Content-Disposition`）；「查询/重置/导出」工具条 + URL 条件同步；两种日期选择（列表 ≤31 天 / 报表月范围 ≤12 个连续月）；默认整月。

**Blocked by:** None (can start immediately)

**Status:** done（2026-11-29，合并 `3ad49ec`）

- [x] 后端引入 POI（`poi-ooxml`），OWASP 依赖检查无高危
- [x] xlsx 写入件单测：多行读回一致、公式前缀转义、超限异常可映射为 `422`
- [x] 下载钩子组件测试：blob 保存、JSON 错误体展示 `traceId`、文件名解析
- [x] 工具条 / 日期选择组件测试：查询重置、整月默认、范围上限校验、URL 同步
- [x] ArchUnit 与包结构测试通过（公共件落在 `shared` 允许的层）

**交付记录**：`shared/support/XlsxStreamer`（`new XlsxStreamer(maxRows).write(out, columns, rows)`；`XlsxColumn.text/decimal/date` + 按列 `withoutEscape()`；TEXT 一律字符串单元格，命中公式前缀用 quote-prefix 样式让 Excel 按文本处理；超限抛 `XlsxRowLimitExceededException`，类注释写明调用方先 COUNT）；前端 `api/download.ts`（`requestDownload`、`parseFilenameFromDisposition`，复用 `client.ts` 导出的 `buildUrl`/`toErrorResponse`）、`components/export/useExport.ts`（`exporting/error/exportFile`，网络异常包装为既有兜底码 `COMMON_INTERNAL_ERROR`）、`components/server-list/ListToolbar`、`DayRangePicker`、`MonthRangePicker`，`useUrlQueryState` 增 `mode: 'day' | 'month'`（月模式默认当月、≤12 个连续月、URL 同步）。评审后收口：移除已被取代且无页面使用的 `QueryFilterBar`；删除无调用方的全局转义开关；`shared/README.md` 补 `support/` 说明。OWASP（OSS Index 快速模式）通过，POI 零命中。精度口径：金额以 Excel 数值单元格（IEEE double）存储，超 15 位有效数字有精度损失，一期 `NUMERIC(28,2)` 内不触及。
