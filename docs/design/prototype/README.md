# prototype — 产品原型

## 定位

存放产品原型资产：高保真原型图、交互稿、页面设计导出等。

## 可交互原型（本目录根）

以 [会计中台系统概要设计](../会计中台系统概要设计.md) 为技术基线、[财务中台BRD](../../requirements/财务中台BRD.md) 为范围权威口径，参考 [会计中台PRD](../../requirements/会计中台PRD.md) 页面细节实现的一期 P0 高保真可交互原型。

- **技术形态**：Vite + React 19 + TypeScript（独立工程，不依赖仓库 `web/` 构建体系）
- **视觉基调**：Linear 式深色侧栏 + Vercel 式浅色内容区（极简、高信息密度、表格优先）
- **覆盖范围**：P0 核心闭环 20 个页面，严格按概要设计 §4.1 六个一级菜单：

| 一级菜单 | 页面 |
| --- | --- |
| 基础管理 | 科目管理 · 值集字典 · 凭证表定义 |
| 数据引擎 | 接口定义 · 数据规则 · 条件组 · 数据映射 · 导入数据查看 |
| 会计引擎 | 事件来源 · 会计事件 · 会计分类与规则 · 映射维护 |
| 账务处理 | 事件账务 · 手工凭证 · 关账检查 |
| 查询报表 | 凭证分录 · 科目明细账 · 科目余额表 · 业财对账 |
| 任务中心 | 计划任务与运行日志 |

- **演示场景**：内置 PAY_ORDER 支付订单演示数据，可演示 ATS-1～ATS-5 关键交互（自动入账、失败回滚、红冲负数事实、手工凭证借贷校验与复核、关账检查异常清单、业财对账差异定位、三级穿透）。
- **交互约定**（对齐概要设计 §4.2）：列表查询/重置/分页、金额右对齐等宽数字、状态统一字典与颜色、危险动作二次确认并说明影响范围、抽屉详情与连续穿透。

### 运行

```bash
cd docs/design/prototype
pnpm install
pnpm dev        # 开发预览 http://localhost:5173
pnpm build      # 产物输出至 dist/（hash 路由，任意静态服务器可托管）
```

构建脚本白名单已在 [pnpm-workspace.yaml](./pnpm-workspace.yaml) 中声明（`allowBuilds: esbuild`，兼容 pnpm 10 的 `onlyBuiltDependencies`），正常情况下 `pnpm install` 不会触发构建审批。若你的 pnpm 版本仍提示 `ERR_PNPM_IGNORED_BUILDS`，按提示执行一次交互式的 `pnpm approve-builds` 勾选 `esbuild` 即可。

## 与 PRD 插图目录的关系

[会计中台PRD.md](../../requirements/会计中台PRD.md) v0.9 的原始插图（61 张，含原型截图与流程图）位于 `docs/requirements/assets/accounting-prd/`，随 PRD 文档存放，**不迁移至此**；两者通过 PRD 内引用保持关联。

## 约定

- 新增原型按页面/模块建子目录（如 `masterdata/`、`posting/`），文件名与概要设计 §4.1 二级页面对应。
- 原型更新产生新版本文件时保留旧版本或以版本后缀区分，不静默覆盖已被引用的文件。
