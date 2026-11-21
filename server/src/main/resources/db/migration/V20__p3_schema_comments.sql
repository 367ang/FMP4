-- V20 schema 注释补齐（遗留观察项处置：V20 序号空缺填平 + P3 数据引擎核心表 COMMENT 元数据）
-- 背景：P3 五波次（W1-W5）迁移序号为 V14-V19、V21——W4 三票（08 防覆盖/09 导入查看/10 Kafka
--      管线）均零迁移（V19 一体承载），V21 由 P3-11 指定，V20 序号在交付历史中空缺
--      （M3 报告 §6.2 留痕）。本迁移填平序号空缺，使迁移链 V14-V21 连续。
-- 内容：P3 数据引擎核心表与关键列的 COMMENT 元数据，注释内容为 V14-V21 各迁移文件头与
--      列内注释的提炼，与实现语义一致，不引入任何新行为（update_existing 采用 P3-W4-08
--      收窄后的现行语义：「该规则的记录允许显式更正」）。
-- 约束：expand-only（仅 COMMENT ON，无任何表结构/数据变更，向后兼容）；
--      COMMENT ON 天然幂等可重复执行，重复应用以最后一次为准。
-- 幂等：COMMENT ON 可重复执行。

-- ========== 事实层（V14 重塑重建） ==========
COMMENT ON TABLE ingest_request IS
    '接入请求批次头（上游 HTTPS/Kafka 统一管线）：请求级幂等（idempotency_key + payload_hash）与
     状态机 RECEIVED/VALIDATED/REJECTED/SYNCED；batchId 即本表 id';
COMMENT ON TABLE interface_header IS
    '接口报文头行（上游报文头信息 + 结构化错误明细 error_details，随批次状态流转）';
COMMENT ON TABLE interface_line IS
    '接口报文行：行级状态（VALIDATED/REJECTED/DUPLICATE/SYNCED/SYNC_FAILED 等）+ 行级报文哈希 +
     结构化错误明细（rule/fieldPath/recordIndex），行级隔离验证的事实载体';
COMMENT ON TABLE target_record IS
    '目标记录统一控制字段（source_record_key 防重键、source_version 来源版本、accounting_status
     等三态控制字段）；同键记录由部分唯一索引兜底防重';
COMMENT ON TABLE tgt_pay_order IS
    '目标表 PAY_ORDER 强类型业务字段（与 target_record 同 id 关联；金额 NUMERIC，禁浮点）';
COMMENT ON VIEW v_tgt_pay_order IS
    'PAY_ORDER 目标逻辑视图（业务字段与控制字段联合暴露，供筛选/映射/数据规则配置引用；
     字段元数据登记于 filter_field_meta）';

-- ========== 配置层（V15/V16/V18） ==========
COMMENT ON TABLE interface_def IS
    '接口定义头（数据引擎配置起点：上游接入的接口身份与业务唯一键声明；发布生成 interface_version
     不可变版本，DRAFT/FROZEN/DISABLED 状态 CAS 流转）';
COMMENT ON TABLE interface_field_def IS
    '接口字段行：头/行范围、类型/长度/精度/必输、值集引用、业务唯一键组合声明
     （unique_key_flag + unique_key_order 组合成 source_record_key）';
COMMENT ON TABLE interface_version IS
    '接口发布不可变版本（content_json 内联头+字段行快照，content_hash 为规范序列化 SHA-256；
     修改已发布接口须解冻回 DRAFT 后重新发布生成新版本，旧版本永久保留）';
COMMENT ON TABLE data_rule IS
    '数据规则头（绑定接口 → 目标表：字段传递 + 记录筛选门控 + 插入/更新方式；发布经 rule 模块
     通用快照服务写 rule_release，config_type=''data_rule''）';
COMMENT ON TABLE data_rule_field IS
    '数据规则字段行：取值方式 SOURCE_FIELD/CONSTANT/MAPPING + 金额符号 + 字段级更新旗标
     （update_flag 仅在规则 update_existing=true 时可配置）';
COMMENT ON COLUMN data_rule.update_existing IS
    '记录级插入/更新方式。P3-W4-08 收窄后现行语义：同步批不再自动更新已有目标（普通重推不得
     隐式覆盖，同键已存在记 DUPLICATE）；本旗标表示「该规则的记录允许显式更正」（更正端点前置校验），
     update_flag 继续作为更正时的字段范围';

-- ========== 历史与调度（V19/V21/V3） ==========
COMMENT ON TABLE target_record_history IS
    '目标处理历史（append-only）：同步链 INSERT / 更正链 CORRECTION 各追加一行，保存操作后
     source_version、本次输入行哈希（input_line_hash）与执行使用的数据规则发布版本
     （rule_release_id，账务红线 4 版本固定）；不提供更新/删除';
COMMENT ON COLUMN target_record_history.data_rule_id IS
    '本次执行使用的数据规则 ID（历史行内联规则身份：更正链按 operation=INSERT 记录反查首次写入
     规则时不经 rule_release 二次跳转；与 rule_release_id 各记各的）';
COMMENT ON TABLE scheduled_job IS
    '定时任务种子（调度器扫描 cron 到期创建 batch_job，worker 经 shared BatchHandler SPI 执行
     业务批次；next_run_at/last_run_at 为调度元数据，INGESTION_SYNC 种子见 V21）';

-- ========== 关键列补充（语义易误解处；V17/V19 已有注释的列不重复） ==========
COMMENT ON COLUMN ingest_request.idempotency_key IS
    '请求级幂等键：HTTPS 通道为 Idempotency-Key 头；Kafka 通道为合成定位键
     KAFKA|topic|partition|offset（重复投递同 offset 即同键）；V6 搬迁行为
     V6|MIGRATE|<source_record_key>';
COMMENT ON COLUMN ingest_request.sync_release_ids IS
    '首次同步固定的数据规则发布版本集合 [{"dataRuleId":...,"releaseId":...}]（账务红线 4：
     重跑沿用原版本快照还原执行材料，不回查当前最新发布版本；失败行重试按本集合）';
COMMENT ON COLUMN ingest_request.kafka_topic IS
    'Kafka 消费定位元数据 topic（at-least-once 定位；HTTPS 通道为空；
     kafka_partition/kafka_offset 与本列同语义）';
