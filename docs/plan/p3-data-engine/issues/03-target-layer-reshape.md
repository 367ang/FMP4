# 03: 接入事实与目标层一次性重塑（prefactor）

**What to build:** 按概要设计 §7.3/§7.4 将 V6 最小演示结构一次性重塑为正式接入事实与目标层模式：`ingest_request`/`interface_header`/`interface_line`、`target_record` + `tgt_pay_order` + `v_tgt_pay_order`。

**Blocked by:** 无（P3 内部）；阶段前置为 P2 M2 收口

**Status:** ready-for-agent

**已确认的一次性豁免：** 用户于 2026-11-14 明确选择方案 B，并确认仅本机或可重建演示环境、无共享/生产数据、无需旧应用兼容运行，允许对 V6 的 `ingestion_source_record`/`target_record` 做一次性重塑；豁免不扩展到其他表，后续迁移仍须 expand-only。

- [ ] 新增后续 Flyway 迁移，不修改 V6 文件或历史 checksum；旧表重命名为 `legacy_*_v6` 留档，不删除数据
- [ ] 重建正式接入事实表：请求幂等键/报文哈希、业务头、记录行、原始 `payload JSONB`、规范化值、验证状态、错误与 Kafka 定位元数据
- [ ] 重建 `target_record` 统一控制字段：`accounting_date`、状态、来源接口行 ID、`source_record_key`、`source_version`、`source_payload_hash`、批次、`remark`、`row_version` 等
- [ ] 新建 `tgt_pay_order`（`target_id` 一对一，金额 `NUMERIC(28,2)`、日期 `DATE`）与 `v_tgt_pay_order` 逻辑视图，并注册规则字段元数据
- [ ] 若旧表存在记录则迁移到正式结构；业务金额/方向不再以 V6 演示列作为事实来源
- [ ] 数据库唯一约束与索引覆盖接口防重、目标防重、状态/日期/批次查询；迁移在已执行 V6 与全新数据库上均得到同一正式结构
- [ ] 提交说明记录豁免范围；测试覆盖正式结构、视图、约束及旧数据转换（有数据时）
