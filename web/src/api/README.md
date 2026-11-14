# api — OpenAPI 生成类型与请求客户端

本目录存放由 `openapi-typescript` 从后端 OpenAPI 契约（`/v3/api-docs`）生成的类型与请求客户端。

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

```bash
# 后端运行中（http://localhost:8080），从实时契约生成
bash scripts/gen-api.sh

# 后端未启动，从静态契约 web/openapi.json 生成
cd web && pnpm gen:api
```
