# 01: e2e 夹具自足与串行执行

**What to build:** Playwright ATS 旅程在全新数据库上可重复运行：环境准备按「一级 → 二级 → 三级」正确构建科目链并冻结末级；各 spec 串行执行，避免并发同归期批次互相改变整批统计。验收 = 干净 compose 栈（或全新本地库）上 ATS-1～4 全绿，无需预置科目。

**Blocked by:** None (can start immediately)

**Status:** done（2026-11-29，合并 `84de3e9`）

- [x] 环境准备能在空库上构建 1002/2202 的完整科目链（一级→二级→三级）并冻结叶子；链已存在时幂等跳过
- [x] Playwright `workers: 1`；现有「并发测试同归期批次可能改变整批统计」的注释相应更新
- [x] 干净环境 `pnpm e2e` ATS-1～4 全绿；运行环境与命令记录在工单说明中
- [x] 探活门行为不变（后端不可达时显式 skip 退出 0）

**交付记录**：夹具改走 `GET /api/v1/subjects/tree` 判链、缺层按一级→二级→三级补建（1002 = `1`+`00`+`2`，2202 = `2`+`220`+`2`），任一层失败显式抛错（skip 仅保留探活）；`ensureEnvironment` 前置导入数据引擎配置包（PAY_ORDER 与 PAY_ORDER_CANCEL 两套，干净库否则 404）。顺带修正 P4 遗留：demo 上游客户端默认接口白名单补 `PAY_ORDER_CANCEL`（`27201fc`），干净环境不再依赖环境变量。leader 门禁：集成分支重建干净库 `fmp_p5_e2e`、不带环境变量启动后端，`pnpm e2e` 10 passed / 0 failed（57.9s）。运行基线见任务包 README「本机运行基线」。
