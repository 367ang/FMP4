# 04: 科目余额表导出（tracer 闭合）

**What to build:** 余额表页点「导出」，后端按当前条件生成 `.xlsx` 并流式下载，内容与在线查询逐行一致（去掉分页）。tracer 自此闭合：查询 → 页面 → 导出。

**Blocked by:** 03

**Status:** ready-for-agent

- [ ] `GET /api/v1/reports/subject-balances/export`：与分页查询共用条件与 WHERE（同一查询服务的 keyset 导出方法），每批 2,000 行，导出语句设超时；响应带 `Content-Disposition`
- [ ] 单次上限 100,000 行 → `422` 统一错误体；异步请求超时对齐反向代理 120s
- [ ] IT：导出 xlsx 解析后的行集 = 同条件在线 JSON 行集；超限用例
- [ ] 页面导出按钮经下载钩子；失败展示 `traceId`（组件测试）
- [ ] 公式前缀转义对科目名称等文本列生效
