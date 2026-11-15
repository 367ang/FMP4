# 10: Kafka 接收通道接入统一管线

**What to build:** 将 P1 Kafka 消费骨架接入与 HTTPS 相同的接口发布、验证、双重防重、数据规则、目标同步和防覆盖管线，避免形成第二套语义。

**Blocked by:** 08 来源版本与防覆盖

**Status:** ready-for-agent

- [ ] 复用并改造 `UpstreamRecordListener`/`IngestionConsumeService`， Kafka 消息与 HTTPS 调用同一接入应用服务，不复制验证/同步/防重实现
- [ ] 消息声明 `sourceSystem`、接口码、业务头与记录；仅已发布接口可进入目标层，Kafka topic/partition/offset 保存到接入事实
- [ ] 请求/消息幂等、业务唯一键、错误明细、固定 `release_id`、来源版本与状态防覆盖语义与 HTTPS 一致
- [ ] 数据库事务成功后才确认消费位点；失败可重试，at-least-once 重复投递不重复写接口行或目标事实
- [ ] PAY_ORDER Kafka 样本完成从 `fmp.ingestion.pay-order` 到 `v_tgt_pay_order` 的集成验证，错误同样定位到记录和字段
- [ ] 测试覆盖重复投递、消费失败后重试、无效消息、与 HTTPS 同业务键竞争及两条通道结果一致性
