# 01: e2e 夹具自足与串行执行

**What to build:** Playwright ATS 旅程在全新数据库上可重复运行：环境准备按「一级 → 二级 → 三级」正确构建科目链并冻结末级；各 spec 串行执行，避免并发同归期批次互相改变整批统计。验收 = 干净 compose 栈（或全新本地库）上 ATS-1～4 全绿，无需预置科目。

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] 环境准备能在空库上构建 1002/2202 的完整科目链（一级→二级→三级）并冻结叶子；链已存在时幂等跳过
- [ ] Playwright `workers: 1`；现有「并发测试同归期批次可能改变整批统计」的注释相应更新
- [ ] 干净环境 `pnpm e2e` ATS-1～4 全绿；运行环境与命令记录在工单说明中
- [ ] 探活门行为不变（后端不可达时显式 skip 退出 0）
