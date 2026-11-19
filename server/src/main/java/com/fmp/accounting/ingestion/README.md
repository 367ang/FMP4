# ingestion — 数据接入

| 项 | 内容 |
| --- | --- |
| 职责 | 接口定义（头行、唯一键、发布）、上游接入（HTTPS 通用接口 + Kafka 消费通道 K1）、原始报文存储、请求与业务双重防重、接口验证（完整错误明细）、目标层同步与来源版本控制 |
| 不承担 | 凭证生成 |
| 表所有权 | `interface_def` · `interface_version` · `interface_field_def` · `data_rule` · `data_rule_field` · `ingest_request` · `interface_header` · `interface_line` · `target_record` · `tgt_*` · `v_tgt_*`（逻辑视图） |
| 建设阶段 | P3 进行中：P3-03（V14 接入事实与目标层重塑）、P3-05（V15 接口定义 + 页面）、P3-07（V16 interface_version：发布/解冻/停用 CAS + 配置模板导入/导出）、P3-08（上游 HTTPS 接收 + 请求级防重：正式接收端点替换 P1 Stub、content_json 驱动验证、行级 DUPLICATE、最小接口权限）、P3-05-W3（V17 行级隔离验证：无效行 REJECTED + error_details 落库、有效行 VALIDATED 待同步、请求内/跨请求重复可区分、/interface-lines 分页与 traceId）与 P3-06-W3（V18 data_rule/data_rule_field：数据规则维护、绑定接口+目标表、字段取值三型+符号+相容性校验、发布复用 rule_release 快照 + 数据规则页）已交付；数据规则执行归后续票（P3-07 数据规则执行） |

## 分层

`api/` 上游通用接口 `/api/v1/ingestion/{interfaceCode}/records`、批次查询、配置模板导入导出 · `service/` 验证、防重、数据规则维护与发布、数据规则执行、目标同步 · `domain/` 接口契约、验证结果、目标状态机（`NEW`/`NO_POSTING`/`GENERATED`/`GENERATED_ERROR`/`REV_GENERATED`…）· `infra/` 对应 Mapper。

## 关键约束

- 未发布接口拒绝接收；同一业务键同报文哈希重推返回原结果，不同报文仅 `NEW` 时显式更正递增 `source_version`；`GENERATED`/`REV_GENERATED` 不可覆盖。
- 验证一次性返回并保存全部不符合项（类型、必输、长度、精度、枚举、唯一键），错误定位到记录和字段（recordIndex/fieldPath/rule/message）；行级隔离：无效行落库 REJECTED 留痕、有效行 VALIDATED 待同步不回滚整批，请求内重复（DUPLICATE_IN_REQUEST）与跨请求已存在（DUPLICATE_KEY_EXISTS）不入库、摘要入请求 error_message。
- 历史补推按 `accounting_date` 归期；原始报文保留 12 个月（清理动作归 audit 模块留痕）。
