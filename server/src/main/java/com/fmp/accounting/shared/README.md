# shared — 跨模块共享内核

## 定位

仅存放横切契约与支撑设施，**禁止放置任何业务逻辑**。业务模块依赖 shared，shared 不依赖任何业务模块；依赖方向由 `test/.../arch/` 的 ArchUnit 规则固化。

## 内容

| 子包 | 放置内容 |
| --- | --- |
| `api/` | 统一错误体（`code` / `message` / `details` / `traceId`）、分页参数与响应约定、金额（十进制字符串）与日期（`yyyy-MM-dd` / ISO 8601）序列化规则 |
| `config/` | Spring Security、Spring Session Redis、MyBatis、Actuator / Micrometer 等全局配置 |
| `support/` | 审计上下文、traceId 贯通、幂等键生成（Redis 短时缓存，R2）、统一导出的流式 xlsx 写入件（`XlsxStreamer`，无业务逻辑）等横切支撑 |

## 约束

- 单一业务模块专用的类型不得放入 shared；出现第二个使用方之前先留在所属模块内。
- shared 中不得出现任何表所有权（Mapper、SQL）。
