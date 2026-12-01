# 03: 报表骨架 + 科目余额表（tracer bullet）

**What to build:** 财务打开「查询报表 › 科目余额表」，按日或月、科目级别（一/二/三级）、科目、币种查询，看到每个科目 × 期间的期初余额（方向 + 绝对值）、借方发生、贷方发生、期末余额；服务端分页、条件进 URL、默认当月。这是 P5 的 tracer：`reporting` 模块从此有真实骨架（api/service/infra + 只读 SQL，读科目与投影表不依赖其它模块），页面接上 02 的公共件。

**Blocked by:** 01、02

**Status:** done（2026-11-29，合并见集成分支 merge 记录）

- [x] `GET /api/v1/reports/subject-balances` 强类型契约；日维度 ≤31 天、月维度 ≤12 个连续月，越界返回 400
- [x] 口径：一/二级行 = 末级后代之和（科目父子关系自连接，固定三级）；期初 = 期间开始前 `net_change` 累计；期末 = 期初 + 本期净额；日/月同源；按币种分行；一期不折算
- [x] 勾稽 IT（S3 夹具种数）：Σ三级行 = 父级行；期初 + 借 − 贷 = 期末；月行 = Σ日行；晚到历史数据与跨月红冲后期初期末正确；未复核/已回滚凭证不出现
- [x] 页面：级别/币种/科目/日或月筛选、分页、URL 同步、金额右对齐、方向列；页面测试（S4）5 例
- [x] ATS-1 增补：余额表中 1002/2202 发生 ≥1,000、期末余额方向正确、期初 + 借 − 贷 = 期末（干净库 11 passed）
- [x] `reporting` 模块 README 从占位改为实际结构；ArchUnit / 包结构测试通过
- [x] 概要设计 §9.1/§7.7 补充展示约定（方向 + 绝对值）与报表日期跨度规则

**交付记录**：端点入参 `dimension`(DAY|MONTH)、`from`/`to`、`level`、`subjectCode`（前缀，作用于报表层级科目，选一级即含子树）、`currency`、`page/pageSize`；出参 `SubjectBalanceRow`（科目/上级/所属一级、币种、期间、期初方向与金额、借贷发生、期末方向与金额，金额两位小数十进制字符串）；错误码 `REPORT_RANGE_TOO_WIDE`/`REPORT_RANGE_REVERSED`/`REPORT_DATE_INVALID`/`REPORT_MONTH_INVALID`/`REPORT_DIMENSION_INVALID`/`REPORT_LEVEL_INVALID`。已登记口径：范围内「期初≠0 ∨ 期末≠0 ∨ 借≠0 ∨ 贷≠0」的期间都出行（零发生但余额非零的期间逐期出行，已写入 §7.7）；期间轴推进与分页在服务层内存完成，行数受日 ≤31 天/月 ≤12 月上限约束；e2e 的月份取凭证会计日期所在月（黄金样本凭证日期 = trans_date 所在月，与目标记录归期常量 2026-01-31 无关）。评审判断题留待收口：`dimension` 以字符串贯穿 service→Mapper；SQL 与 Java 双重排序；两个聚合行 record 字段近乎全同。`web/src/api/reports.ts` 沿用 `api/` 目录的 4 空格缩进先例（与 `.editorconfig` 的 2 空格不一致属既有混用，收口时统一）。

**收口结论（工单 15）**：`dimension` 字符串贯穿、SQL/Java 双重排序、api/ 目录 4 空格缩进混用（仅登记、不整目录重排）→ **(b) 二期候选**；两个聚合行 record 字段近似全同 → **(c) 不处理**（重构收益低于冻结期回归风险）。
