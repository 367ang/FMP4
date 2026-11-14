# 11: 条件 AST 求值与类型检查

**What to build:** 后端解释 AST，支持 `EQ/NE/GT/GE/LT/LE/BETWEEN/IN/LIKE/CONTAINS/IS_NULL/NOT_NULL`；空值只由 `IS_NULL/NOT_NULL` 处理，不参与大小比较；`BETWEEN` 包含两端。

**Blocked by:** 05 条件组 AST 建模 + CRUD API

**Status:** ready-for-agent

- [ ] AST 求值引擎支持全部操作符（§4.3 操作符清单）
- [ ] 类型检查（数字/日期/字符串）
- [ ] 空值边界：只由 `IS_NULL/NOT_NULL` 显式处理；`BETWEEN` 含起止值
- [ ] 单元测试覆盖边界与非法类型
