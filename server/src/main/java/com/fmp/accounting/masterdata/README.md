# masterdata — 基础配置（主数据）

| 项 | 内容 |
| --- | --- |
| 职责 | 三级科目、值集及值项、凭证表（头行结构）及引用约束 |
| 不承担 | 业务规则执行 |
| 表所有权 | `subject` · `value_set` · `value_set_item` · `voucher_template` · `voucher_template_field` |
| 建设阶段 | P2（W4～W6，P2-01～P2-03） |

## 分层

`api/` 科目/值集/凭证表端点 · `service/` 主数据用例与引用校验 · `domain/` 科目树、值集、凭证表结构模型 · `infra/` 对应 Mapper。

## 列表排序契约（ADR-0010）

`GET /api/v1/value-sets`、`GET /api/v1/voucher-templates` 支持 `sortField`（enum 白名单：值集
code/name/definitionType/status/version/updatedAt，凭证表 code/name/status/rowVersion/updatedAt）+
`sortOrder`（asc|desc）；只传 sortField 默认升序，全空 = 默认编码序，非法 400
（`MD_SORT_FIELD_INVALID` / `MD_SORT_ORDER_INVALID`）。校验机制经 `shared/api/ListSortSupport`
（B3a 泛化，白名单常量留在各模块 Controller），mapper `<choose>` 映射固定列名（红线 9）。

## 关键约束

- 科目三级树；编码/属性/级别不可改；被引用对象不可物理删除；冻结语义遵循统一版本模型。
- 凭证表字段定义类型、必输、长度、精度、汇总方式、反冲标识。
- 值集支持自由/类似/结构定义及显示、停用和引用。
