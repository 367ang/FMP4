# FMP4 本地开发 / 演示环境（Docker Compose）

> 对应任务：P1-02-b。
> 拓扑对应概要设计 §12.1：PostgreSQL + MinIO + Kafka(KRaft) + Redis（可选：后端 + 前端 + Nginx 同源反代）。

## 服务清单

| 服务 | 容器名 | 端口（宿主机） | 数据卷 | 说明 |
| --- | --- | --- | --- | --- |
| `postgres` | `fmp4-postgres` | `127.0.0.1:5432` | `postgres_data` | PostgreSQL 16，初始化库 `fmp_dev` |
| `minio` | `fmp4-minio` | `127.0.0.1:9000` (S3 API) / `9001` (控制台) | `minio_data` | 凭证附件私有桶存储 |
| `minio-init` | `fmp4-minio-init` | — | — | 一次性 job：创建私有桶（默认 `fmp-attachment`），完成后退出 |
| `kafka` | `fmp4-kafka` | `127.0.0.1:9092` | `kafka_data` | KRaft 单节点；仅上游接入用，**不承载账务主链路** |
| `redis` | `fmp4-redis` | `127.0.0.1:6379` | `redis_data` | 会话 + 幂等键缓存；**不用于账表缓存与账务锁** |
| `server` (profile=`app`) | `fmp4-server` | `127.0.0.1:8080` | — | 后端（可选编排） |
| `web` (profile=`app`) | `fmp4-web` | `127.0.0.1:80` | — | 前端 + Nginx，同源反代 `/api` → `server:8080` |

## 快速开始

```bash
# 1. 准备环境变量（首次）
cp deploy/docker/env.example deploy/docker/.env
# 编辑 deploy/docker/.env，至少把 POSTGRES_PASSWORD / MINIO_ROOT_PASSWORD 改成本地随机值
# （模板刻意命名为 env.example 而非 .env.example，避免被根 .gitignore 的 .env* 误伤）

# 2. 仅启动基础设施（P1-02-b 验收口径：四服务健康）
docker compose -f deploy/docker/docker-compose.yml --env-file deploy/docker/.env up -d postgres minio minio-init kafka redis

# 3. 查看健康状态
docker compose -f deploy/docker/docker-compose.yml --env-file deploy/docker/.env ps

# 4. 停止并回收（保留数据卷）
docker compose -f deploy/docker/docker-compose.yml --env-file deploy/docker/.env down

# 5. 完全清理（含数据卷，慎用）
docker compose -f deploy/docker/docker-compose.yml --env-file deploy/docker/.env down -v
```

### 可选：连同应用一起编排（P1-02-c 镜像）

```bash
# 构建并拉起整套栈（含 server 与 web）
docker compose -f deploy/docker/docker-compose.yml --env-file deploy/docker/.env --profile app up -d --build
```

访问 `http://localhost/`（前端静态资源由 Nginx 提供，`/api` 由 Nginx 同源反代到 `server:8080`）。

## 健康检查

四个基础服务都带 `healthcheck`，可以用以下命令观察：

```bash
docker compose -f deploy/docker/docker-compose.yml ps          # STATUS 列应为 healthy
docker logs fmp4-minio-init                                    # 查看私有桶初始化日志
```

## 与实施计划的对应关系

- **P1-02-b**：本目录 compose + README
- **P1-02-c**：`Dockerfile.server` / `Dockerfile.web` / `deploy/nginx/nginx.conf`
- **P1-08-b**：MinIO 附件上传/下载样本（依赖本 compose）
- **P1-08-c**：Kafka 消费通道（依赖本 compose 的 `kafka:29092`）
- **P1-08-d**：Redis 会话 / 幂等键（依赖本 compose 的 `redis:6379`）

## 常见排错

| 现象 | 排查 |
| --- | --- |
| `POSTGRES_PASSWORD:?必须设置` 报错 | 忘记 `--env-file` 或 `.env` 里缺该变量 |
| `minio-init` 反复重启 | 看 `docker logs fmp4-minio`；多数是 MinIO 密码长度不足 8 位 |
| Kafka 健康检查一直 `starting` | 首次拉取镜像较慢，等待 `start_period: 20s` 后再观察 |
| 端口被占用 | 修改 `.env` 里对应的 `*_PORT` |
