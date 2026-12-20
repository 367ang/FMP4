# FMP4 会计中台 · 本地启动指南

> 对象：`/Users/a367/coding/FMP4`（FMP4 会计中台，main 分支）。
> 依据：[README.md](/Users/a367/coding/FMP4/README.md#L23-L41)、[deploy/docker/README.md](/Users/a367/coding/FMP4/deploy/docker/README.md#L18-L46)、[docker-compose.yml](/Users/a367/coding/FMP4/deploy/docker/docker-compose.yml)、[application.yml](/Users/a367/coding/FMP4/server/src/main/resources/application.yml#L13-L49)、[vite.config.ts](/Users/a367/coding/FMP4/web/vite.config.ts#L12-L25)。

## 0. 先看懂整体结构

```text
浏览器 → 前端 Vite dev server（5173，或 5174）── /api 代理 → 后端 Spring Boot :8080
                                                         ├→ PostgreSQL :5432（库 fmp_dev）
                                                         ├→ Redis :6379
                                                         ├→ Kafka :9092
                                                         └→ MinIO :9000（S3 API）/ :9001（控制台）
```

| 组件 | 地址 | 作用 |
| --- | --- | --- |
| `postgres` | `127.0.0.1:5432` | PostgreSQL 16，初始化库 `fmp_dev`，业务数据 |
| `redis` | `127.0.0.1:6379` | 登录会话 + 幂等键/请求防重缓存 |
| `kafka` | `127.0.0.1:9092` | KRaft 单节点，仅上游接入的接收通道 |
| `minio` | `127.0.0.1:9000` / `9001` | 凭证附件私有桶存储（9001 是 Web 控制台） |
| `server` | `127.0.0.1:8080` | Spring Boot 后端 API |
| `web` | `127.0.0.1:5173` 或 `5174` | React + Vite 前端 dev server；`/api` 代理到 `127.0.0.1:8080` |

## 1. 标准路线：从零首次启动

### 第 1 步：确认前置环境

```bash
java -version        # 需要 Java 21（server/pom.xml 的 maven.compiler.release=21）
node -v              # 需要 Node.js ≥ 22
pnpm -v              # 需要 pnpm 12（package.json 的 packageManager: pnpm@12.5.1）
docker --version     # Docker Compose，用来拉起 4 个基础设施
```

**这一步的含义**：先确认工具链版本满足项目要求，避免启动到一半因版本不匹配报错。本机已装 Node v24.24.0、pnpm 12.30.1、Maven 3.10.3；Java 21 在 `/opt/homebrew/opt/openjdk@21`，但当前 shell 的 `java -version` 找不到默认运行时，手动跑 Maven 前要设置 `export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home`。本机没有 `docker` 命令，可直接看第 3 节的现成路线。

### 第 2 步：首次准备环境变量文件

```bash
cd /Users/a367/coding/FMP4
cp deploy/docker/env.example deploy/docker/.env
# 编辑 deploy/docker/.env：至少把 POSTGRES_PASSWORD、MINIO_ROOT_PASSWORD 改成本地随机值
```

**这一步的含义**：`env.example` 是 Docker Compose 的变量模板；复制出来的 `.env` 供 `--env-file` 做 `${...}` 插值（数据库密码、端口等）。`.env` 已被 `.gitignore` 忽略，不会提交；`MINIO_ROOT_PASSWORD` 至少 8 位。它只服务 Compose，不是 Spring Boot 读取的 `.env`。

### 第 3 步：启动 4 个基础设施

```bash
docker compose -f deploy/docker/docker-compose.yml --env-file deploy/docker/.env up -d postgres minio minio-init kafka redis
```

**这一步的含义**：`-f` 指定 compose 文件，`--env-file` 传入上一步的变量，`up -d` 在后台创建网络/数据卷并启动这些容器。其中 `minio-init` 是一次性 job：创建私有桶 `fmp-attachment` 后退出；其余 4 个是常驻服务。不要漏写 `--env-file`，否则会报 `POSTGRES_PASSWORD:?必须设置`。

```bash
docker compose -f deploy/docker/docker-compose.yml --env-file deploy/docker/.env ps
docker logs fmp4-minio-init
```

**这一步的含义**：看 `STATUS` 列是否 `healthy`（4 个基础服务），并确认 `minio-init` 的私有桶初始化成功。Kafka 首次拉镜像可能 `starting` 20 秒左右。

### 第 4 步：启动后端

```bash
cd server
mvn spring-boot:run
```

**这一步的含义**：Maven 的 `spring-boot:run` 插件编译并启动 Spring Boot 内嵌 Tomcat，监听 `8080`；启动时 Flyway 会自动执行 `src/main/resources/db/migration` 的迁移建表。它按 `application.yml` 的默认值连接本机 PostgreSQL（`fmp_dev`）、Redis、Kafka、MinIO，并可用 `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` 等环境变量覆盖。保持这个终端运行。

注意：若用第 3 步 Docker 起的基础设施，而后端跑在本机，要把 `deploy/docker/.env` 里的值同步给后端环境变量：`DB_USERNAME` 对应 `POSTGRES_USER`，`DB_PASSWORD` 对应 `POSTGRES_PASSWORD`，`MINIO_ACCESS_KEY` 对应 `MINIO_ROOT_USER`，`MINIO_SECRET_KEY` 对应 `MINIO_ROOT_PASSWORD`（`--profile app` 的容器方式已自动注入这些值）。

验证：

```bash
curl http://127.0.0.1:8080/actuator/health   # 应返回 "status":"UP"
```

Swagger UI：`http://127.0.0.1:8080/swagger-ui.html`，OpenAPI：`http://127.0.0.1:8080/v3/api-docs`。**含义**：确认后端已经启动且数据库等依赖健康。

### 第 5 步：启动前端

```bash
cd ../web
pnpm install     # 首次才需要：按 pnpm-lock.yaml 安装依赖
pnpm dev         # = vite
```

**这一步的含义**：`pnpm install` 安装前端依赖；`pnpm dev` 启动 Vite 开发服务器（热更新）。`vite.config.ts` 里设了 `host: '127.0.0.1'`、`port: 5173`，并把 `/api` 代理到 `http://127.0.0.1:8080`（开发环境避免跨域）。打开终端里打印的 `http://127.0.0.1:5173/` 即可。

### 第 6 步：确认与质量检查（可选）

```bash
cd server && mvn verify
cd web && pnpm lint && pnpm typecheck && pnpm test
cd web && pnpm e2e      # 需后端已启动
```

**这一步的含义**：跑后端/前端的测试与静态检查，确认改动没有破坏项目（README 的验证命令）。

### 第 7 步：停止

```bash
docker compose -f deploy/docker/docker-compose.yml --env-file deploy/docker/.env down
```

**这一步的含义**：停掉并删除容器/网络，但保留数据卷（数据不丢）。彻底清理再加 `-v`：`... down -v` 会连数据卷一起删（PostgreSQL/MinIO/Kafka/Redis 数据，慎用）。第 4、5 步的终端进程用 `Ctrl+C` 停止。

## 2. 可选：整套栈用 Docker 一起跑

```bash
docker compose -f deploy/docker/docker-compose.yml --env-file deploy/docker/.env --profile app up -d --build
```

**这一步的含义**：`--profile app` 启用可选的 `server` / `web` 服务，`--build` 按 `Dockerfile.server` / `Dockerfile.web` 构建镜像。前端由 Nginx 在 `http://localhost/` 提供，并把 `/api` 同源反代到 `server:8080`。适合演示/整体验证，不需要本机装 Java/Node。

## 3. 这台 Mac 的现成路线（无 Docker）

本机没有 `docker` 命令，但已安装 Homebrew 版的 PostgreSQL 16 / Redis / Kafka / MinIO 及 FMP4 的两个 LaunchAgent，并提供 [scripts/fmp4-ctl.sh](/Users/a367/coding/FMP4/scripts/fmp4-ctl.sh) 按需启停。

```bash
cd /Users/a367/coding/FMP4
./scripts/fmp4-ctl.sh up
./scripts/fmp4-ctl.sh status
```

**这条命令的含义**：脚本按 `pg → redis → kafka → minio → server → web` 的顺序，用 `launchctl bootstrap` / `kickstart` 拉起对应的 6 个服务，然后逐个轮询端口（5432 / 6379 / 9092 / 9000 / 8080 / 5174），每个最多等 60 秒。启动完打开 `http://127.0.0.1:5174/`（注意此路线的 web 端口是 5174）。

- 查看状态：`./scripts/fmp4-ctl.sh status`
- 查看日志：`./scripts/fmp4-ctl.sh logs server 100`（服务名可为 pg|redis|kafka|minio|server|web）
- 停止：`./scripts/fmp4-ctl.sh down`
- 我刚才运行 `status` 的结果：6 个服务均为“未加载”、端口均未监听 → 需要先 `up`。

另一套 macOS 常驻服务管理（[scripts/dev-server.sh](/Users/a367/coding/FMP4/scripts/dev-server.sh)）：`./scripts/dev-server.sh server install` / `./scripts/dev-server.sh web install` 会生成 `~/Library/LaunchAgents/com.fmp4.backend.plist`（:8080）和 `com.fmp4.web.plist`（:5174），`RunAtLoad` 登录自启、`KeepAlive` 崩溃拉起，日志在 `~/Library/Logs/fmp4-backend.log` 与 `fmp4-web.log`；支持 `status | start | stop | restart | logs [n] | uninstall`，加 `--manual` 则 `RunAtLoad=false`（由 fmp4-ctl.sh 手动拉起）。
