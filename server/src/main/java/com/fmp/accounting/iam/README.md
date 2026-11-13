# iam — 认证与基础权限

| 项 | 内容 |
| --- | --- |
| 职责 | 登录、会话（Spring Session Redis）、基础功能权限、上游客户端认证（HMAC-SHA256 报文签名 + 时间戳/nonce/防重放） |
| 不承担 | 二期组织级授权模型 |
| 表所有权 | `app_user` · `app_role` |
| 建设阶段 | P1（W2～W3）；上游认证随 P3 完善（P3-02） |

## 分层

`api/` 认证与账号端点 · `service/` 登录、会话、权限判定 · `domain/` 用户、角色、权限模型 · `infra/` 对应 Mapper。

## 关键约束

- 密码仅保存 BCrypt 哈希；Cookie 使用 `HttpOnly + Secure + SameSite`，写操作启用 CSRF 防护。
- 权限在前端路由和后端 API 双重校验，不能仅隐藏按钮。
- 一期仅默认组织/账套，后端仍强制写入和过滤默认范围。
