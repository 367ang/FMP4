# P2 波次 1/2（票 01–14、16）代码审查报告

- 审查区间：`69ffa7b...fca13fa`（显式 SHA 固定端点，不受集成分支继续推进影响）
- 分支：`feat/p2-config-base` @ `fca13fa`
- 覆盖票：01–14、16（15、17、18 尚未完成，属预期，不计缺失）
- 生成时间：2026-11-14
- 审查方式：Standards / Spec 双轴并行子代理，结果独立呈现，不合并不重排

## Standards

审查完成。已逐一读取 AGENTS.md、.editorconfig、5 份模块 README、概要设计 §4.2/§5/§7.3/§10，并分块核对了 69ffa7b...fca13fa 的手写源码（迁移 V7–V12、6 个 service、Mapper XML、5 个前端页面、测试）。

### 硬违规（文档化标准）

1. **冻结语义可被普通 CRUD 旁路（最严重）**。`FilterGroupService.update`、`MappingDefService.update`、`VoucherTemplateService.update`、`SubjectService.update` 均接受请求中的 `status` 直写（仅 rowVersion 乐观锁，无前置状态检查），create 亦接受 `status=FROZEN`。既可编辑 FROZEN 行内容（违反概设 §5.2「FROZEN：内容不可变」），又可凭 update 直接置 FROZEN，绕过 `/releases/freeze` 的 CAS、422 完整性校验与 `rule_release` 快照，形成「已冻结但无快照」的状态分裂。违反 AGENTS.md 红线 5「所有关键状态迁移使用带前置状态 + row_version 的条件更新……禁止无前置条件的状态覆写」。
2. **前端手写 API 字段类型**。SubjectListPage/ValueSetListPage/VoucherTemplateListPage/FilterGroupListPage/MappingDefListPage 各自手写 interface（如 `SubjectCreatePayload`、`MappingDefRow`）并内联 httpClient 调用，未引用 `src/api/schema.d.ts` 生成类型，也未沿用基线 valueSet.ts 的 `components['schemas'][…]` 模式。违反 AGENTS.md「API 类型由 openapi-typescript 从 OpenAPI 契约生成……不手写字段类型」。
3. **数据库集成测试不用 Testcontainers**。9 个 `*LocalIT.java`（如 SubjectServiceLocalIT）直连 `localhost:5432/fmp_dev`、靠环境变量 `@EnabledIf` 默认跳过。违反 AGENTS.md「数据库集成测试用 Testcontainers（真实 PostgreSQL）」，CI 上这些路径实际不执行。
4. **导入「行级隔离」声明不成立**。`SubjectService.importRow` 捕获 `DuplicateKeyException` 后在同一事务继续处理后续行，但 PG 语句失败后事务已中止，后续行必整体回滚 500，与该类 javadoc「失败行记录行级错误、不中断其余行」相悖；重复编码后继续导入的场景无测试。违反 AGENTS.md 测试要求（DoD）。
5. **解冻未复制新草稿**。`RuleReleaseService.unfreeze` 单行 FROZEN→DRAFT、不新建行；概设 §4.3「『解冻』实际创建新草稿版本」、rule README「解冻即复制新草稿」。注：概设 §5.2 另有「解冻即进入可编辑草稿」表述，文档内部口径不一，快照保留使追溯等价，宜先对齐文档再裁决。
6. **动作端点动词**。SubjectController:98/108 用 `PUT /{id}/freeze|unfreeze`，概设 §10.3 规定 `POST /{resource}/{id}/freeze`（基线 ValueSet disable/enable 已用 PUT，属沿用既有偏差）。

### 判断题（Fowler baseline）

7. possible Duplicated Code + Primitive Obsession：`STATUSES = Set.of("DRAFT","FROZEN","DISABLED")` 与 requireStatus 样板在 5 个 service 镜像（SubjectService:31、VoucherTemplateService:39、FilterGroupService:52、MappingDefService:52 等），而 rule/domain/ConfigStatus 枚举已存在；状态以裸字符串流转。
8. possible Repeated Switches：`"filter_group".equals(configType)` 分发在 freeze/unfreeze 及 ConfigValidateService.validate 三处重复，unfreeze 双分支逐行镜像（RuleReleaseService:2538–2563）。
9. possible Duplicated Code：`parsePage` 在 4 个页面逐字重复（MappingDefListPage:171、FilterGroupListPage:159 等），基线 `src/components/QueryListPage/queryParams.ts` 已有共享实现未复用；5 个列表页（635–782 行）共享同一「URL 参数+Modal+行编辑」形状。
10. possible Data Clumps：`SubjectService.validateAndBuildNew` 12 个平铺参数在创建/导入两路同行。

已抑制（文档背书或工具链已管）：rule 读 ValueSetMapper 打包依赖（概设 §5.2「内联依赖」）、`symbol/concat_order` 预留列（概设 §4.3）、Mapper XML 全 `#{}` 无拼接；合规确认：FilterEvaluator 用 BigDecimal、BETWEEN 含两端、无 now()/random（红线 1/7/8）。

统计：硬违规 6 / 判断题 4

## Spec

审查完成。基于 `git diff 69ffa7b...fca13fa`、15 张票文件与概要设计 §5.2/§5.3/§7.3，按影响降序报告如下。

1. **【c·高】FROZEN「内容不可变」可被普通 CRUD 绕过。** 概设 §5.2:372「FROZEN……内容不可变」、票 14 复选「冻结后内容不可变（状态迁移 CAS）」。但 `FilterGroupUpdateRequest.java:37`、`SubjectUpdateRequest.java:55` 等 update DTO 均接受 status 字段（三值任意），客户端可经普通 PUT 把 FROZEN 行改回 DRAFT、或 create 时直接以 FROZEN 落库（无快照）；冻结后 `FilterGroupService.addCondition`/`MappingDefService.updateItem` 等子资源编辑也不校验 FROZEN。CAS 只存在于 release/freeze 端点内，状态机整体敞开。
2. **【a·高】票 08 引用查询与停用约束未实现。** 票 08 复选「值集引用查询 API（列出引用方对象与版本）」「被引用值集删除被拒绝」「停用行为明确（不再被新配置引用）」。但 `ReferenceQueryService.java:44` 恒返回空列表，注释称 P3 才有真实引用——而同一 diff 的 `V12__mapping_def.sql` 中 `mapping_item.value_set_id REFERENCES value_set(id)` 已构成真实引用。后果：被映射引用的值集删除会落到 DB 外键违例（500），而非票面语义化 409；`MappingDefService.collectItemErrors` 校验值集仅查存在，不查已停用/过期，停用值集仍可被新映射行引用。`ValueSetReferenceLocalIT:55`「引用查询返回空」把空行为固化进测试。
3. **【a·中】票 16「覆盖 §5.3 全部校验规则」实际仅约 2/7。** 概设 392–396 七条中，`ConfigValidateService` 只覆盖值集存在/未过期、字段白名单与类型相容；「凭证表必输字段取值逻辑、类型长度精度相容」「科目/凭证表有效性」未覆盖，「零命中/多命中」测试亦无（测试仅有 VALUE_SET_NOT_FOUND/EXPIRED）。类注释自认 P3/P4 项不在范围，但票文件未像 09 那样记录口径修正。
4. **【a·中】票 14「解冻复制新草稿，切换 current_release_id」未按票面实现。** `RuleReleaseService.unfreeze` 是原行 FROZEN→DRAFT 迁移（注释「不新建行」），无 `current_release_id` 字段与切换；概设 §5.2:375「修改已冻结配置时复制为新草稿……切换 current_release_id」未同步更新。
5. **【c·低】值集过期边界 off-by-one。** 概设 379「effective_to 当日及以后失效」（[from,to) 语义）；`ConfigValidateService` 判 `effectiveTo.isBefore(today)` 才报过期，当日失效的值集可过冻结校验。
6. **【b·低】scope creep：** `ValueSetService.enable`「启用值集」端点（清空 effective_to），票 08 仅要求停用；`ConfigValidateService.collectTree` 的成环防御在单父 FK 结构下不可达，属无效防御。

统计：Spec 轴 6 项（高 2 / 中 2 / 低 2）

## 汇总

- Standards：10 项（硬违规 6 / 判断题 4），最严重为「冻结语义可被普通 CRUD 旁路」（红线 5 / 概设 §5.2）。
- Spec：6 项（高 2 / 中 2 / 低 2），最严重为「票 08 值集引用查询与停用约束未实现」与「FROZEN 内容不可变被 CRUD 绕过」。
