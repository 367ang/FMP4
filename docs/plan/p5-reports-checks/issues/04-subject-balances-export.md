# 04: 科目余额表导出（tracer 闭合）

**What to build:** 余额表页点「导出」，后端按当前条件生成 `.xlsx` 并流式下载，内容与在线查询逐行一致（去掉分页）。tracer 自此闭合：查询 → 页面 → 导出。

**Blocked by:** 03

**Status:** done（2026-11-29，合并 `af64ab6`）

- [x] `GET /api/v1/reports/subject-balances/export`：与分页查询共用条件与 WHERE（同一查询服务的 `exportRows`，按范围上限聚合，每批 2,000 行不适用——见交付记录），导出语句设超时（`timeout="60"`）；响应带 `Content-Disposition`
- [x] 上限 100,000 行 → `422` 统一错误体（`REPORT_EXPORT_TOO_LARGE`，details.total/maxRows）；异步请求超时对齐反向代理 120s
- [x] IT：导出 xlsx 解析后的行集 = 同条件在线 JSON 行集（level 1/2/3 各一例、DAY/MONTH 各一例、方向列中文文案）；超限用例
- [x] 页面导出按钮经下载钩子；失败展示 `traceId`（组件测试）
- [x] 公式前缀转义对科目名称等文本列生效（quote-prefix）

**交付记录**：经 `shared/support/XlsxExportSupport`（06 上提的导出执行模板）写出，文件名 `科目余额表_<from>_<to>.xlsx`。已登记口径：余额表行受日 ≤31 天/月 ≤12 个月约束、聚合行在内存组装，导出以聚合后行数做 `checkLimit` 而非 SQL COUNT（reporting README 已如实表述）；导出把期初/期末拆成「方向」「金额」两列；方向文案前后端各一份（`BalanceDirection.label()` / 前端 `DIRECTION_LABEL`），由 IT 对齐。
