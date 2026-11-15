# api — OpenAPI 生成类型与请求客户端

本目录存放由 `openapi-typescript` 从仓库静态契约 [openapi.json](../openapi.json) 生成的类型与请求客户端。契约由后端 `springdoc-openapi` 的 `/v3/api-docs` 提供，经 `scripts/refresh-openapi.sh` 刷新入库。

- 生成任务见 P1-04-b；契约由后端 P1-04-a 提供（`springdoc-openapi`）。
- 约束：**先契约后页面，不手写字段类型**（见根目录 `AGENTS.md` 前端规则）。

## 文件

| 文件 | 说明 | 是否手改 |
| --- | --- | --- |
| `schema.d.ts` | openapi-typescript 生成的全量类型 | ❌ 生成，重新生成见下 |
| `client.ts` | 轻量 fetch 封装，统一错误体 `ApiError`（code/message/details/traceId） | ✅ 手写 |
| `valueSet.ts` | 值集资源 API（P1-04 契约示例），字段类型来自 `schema.d.ts` | ✅ 手写（仅函数，不写字段类型） |
| `valueSet.test.ts` | 使用生成类型的证明（契约字段变化会使测试失败） | ✅ 手写 |

## 重新生成类型

契约与类型分两步，单一数据源是 `web/openapi.json`：

```bash
# ① 契约变更时（后端开发）：从运行中的后端刷新静态契约
bash scripts/refresh-openapi.sh

# ② 生成前端类型（唯一入口，永远读 web/openapi.json，不直连后端）
cd web && pnpm gen:api
```
