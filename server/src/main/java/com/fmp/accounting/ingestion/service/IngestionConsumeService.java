package com.fmp.accounting.ingestion.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.ingestion.domain.IngestionSourceRecord;
import com.fmp.accounting.ingestion.domain.TargetRecord;
import com.fmp.accounting.ingestion.infra.IngestionSourceRecordMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * K1 消费落库服务（P1-08-c）：消费上游报文 → 接口层校验/防重 → 目标层。
 *
 * <p>语义：at-least-once 消费（手动提交 offset）+ 数据库唯一键兜底
 * （{@code ingestion_source_record.source_record_key} 与 {@code target_record.source_record_key}），
 * 重复投递不重复入目标层（概要设计 §8.2）。
 *
 * <p>红线：金额解析为 {@link BigDecimal}（NUMERIC(28,2)），拒绝浮点；Kafka 仅作上游接入
 * 接收通道，不扩入账务强一致路径——本服务只落到 ingestion 层，凭证生成由会计引擎另行处理。
 *
 * <p>每条记录独立短事务（{@code REQUIRES_NEW}），单条失败不回滚其他记录，也不阻塞后续批次
 * （§8.1 失败隔离）。
 */
@Service
public class IngestionConsumeService {

    private static final Logger log = LoggerFactory.getLogger(IngestionConsumeService.class);

    /** 处理结果：INSERTED 首次落库 / DUPLICATE 重复被唯一键拦截 / REJECTED 校验失败 */
    public enum Outcome {INSERTED, DUPLICATE, REJECTED}

    public record Result(Outcome outcome, Long sourceRecordId, String error) {
    }

    private final IngestionSourceRecordMapper sourceRecordMapper;
    private final TargetRecordMapper targetRecordMapper;
    private final ObjectMapper objectMapper;

    public IngestionConsumeService(IngestionSourceRecordMapper sourceRecordMapper,
                                   TargetRecordMapper targetRecordMapper,
                                   ObjectMapper objectMapper) {
        this.sourceRecordMapper = sourceRecordMapper;
        this.targetRecordMapper = targetRecordMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 消费一条上游报文（JSON 文本，结构对齐 §10.2 records[] 元素 + 头信息）。
     *
     * <p>报文示例：
     * <pre>{@code {"sourceSystem":"PAYMENT","interfaceCode":"PAY_ORDER",
     * "bizNo":"PAY20261101001","transDate":"2026-11-01","amount":"1000.00","direction":"PAY"}}</pre>
     *
     * @param payloadJson 原始报文 JSON 文本
     * @param topic       Kafka topic（消费元数据）
     * @param partition   Kafka 分区
     * @param offset      Kafka offset
     * @return 处理结果
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Result consume(String payloadJson, String topic, int partition, long offset) {
        // 1. 接口层校验（§11.3：类型/必输一次性返回不符合项）
        JsonNode node;
        try {
            node = objectMapper.readTree(payloadJson);
        } catch (Exception e) {
            log.warn("ingestion 报文非合法 JSON, topic={}, partition={}, offset={}", topic, partition, offset);
            return new Result(Outcome.REJECTED, null, "报文非合法 JSON");
        }
        String sourceSystem = text(node, "sourceSystem");
        String interfaceCode = text(node, "interfaceCode");
        String bizNo = text(node, "bizNo");
        StringBuilder errors = new StringBuilder();
        if (isBlank(sourceSystem)) errors.append("sourceSystem 必输;");
        if (isBlank(interfaceCode)) errors.append("interfaceCode 必输;");
        if (isBlank(bizNo)) errors.append("bizNo 必输;");
        LocalDate transDate = null;
        try {
            transDate = LocalDate.parse(text(node, "transDate"));
        } catch (DateTimeParseException | NullPointerException e) {
            errors.append("transDate 须为 yyyy-MM-dd;");
        }
        BigDecimal amount = null;
        try {
            // 金额红线：十进制字符串 → BigDecimal，禁止 double 中转
            amount = new BigDecimal(text(node, "amount"));
        } catch (NumberFormatException | NullPointerException e) {
            errors.append("amount 须为十进制数值字符串;");
        }
        String direction = text(node, "direction");

        // 2. 组装接收层记录（校验失败也落 REJECTED 留痕，便于定位）
        String sourceRecordKey = isBlank(sourceSystem) || isBlank(interfaceCode) || isBlank(bizNo)
                ? null
                : IngestionSourceRecord.buildSourceRecordKey(sourceSystem, interfaceCode, bizNo);
        IngestionSourceRecord record = new IngestionSourceRecord();
        record.setSourceSystem(sourceSystem);
        record.setInterfaceCode(interfaceCode);
        record.setBizNo(bizNo);
        record.setSourceRecordKey(sourceRecordKey == null
                ? "INVALID|" + topic + "|" + partition + "|" + offset
                : sourceRecordKey);
        record.setPayload(payloadJson);
        record.setKafkaTopic(topic);
        record.setKafkaPartition(partition);
        record.setKafkaOffset(offset);

        if (errors.length() > 0) {
            record.setStatus(IngestionSourceRecord.Status.REJECTED.name());
            record.setErrorMessage(errors.toString());
            int inserted = sourceRecordMapper.insertOnConflictDoNothing(record);
            log.info("ingestion 校验失败落 REJECTED, sourceRecordKey={}, errors={}",
                    record.getSourceRecordKey(), errors);
            return new Result(inserted == 0 ? Outcome.DUPLICATE : Outcome.REJECTED,
                    record.getId(), errors.toString());
        }

        // 3. 防重：唯一键兜底（at-least-once 重复投递在此被拦截）
        record.setStatus(IngestionSourceRecord.Status.VALIDATED.name());
        int inserted = sourceRecordMapper.insertOnConflictDoNothing(record);
        if (inserted == 0) {
            log.info("ingestion 重复投递被唯一键拦截, sourceRecordKey={}", sourceRecordKey);
            return new Result(Outcome.DUPLICATE, null, "source_record_key 已存在");
        }

        // 4. 写目标层（同事务内，重复推送不生成重复目标事实）
        TargetRecord target = new TargetRecord();
        target.setSourceRecordKey(sourceRecordKey);
        target.setTargetType(interfaceCode);
        target.setBizNo(bizNo);
        target.setTransDate(transDate);
        target.setAmount(amount);
        target.setDirection(direction);
        target.setAccountingStatus("NEW");
        int targetInserted = targetRecordMapper.insertOnConflictDoNothing(target);

        // 5. 更新接收状态为已同步目标层
        sourceRecordMapper.updateStatus(record.getId(),
                IngestionSourceRecord.Status.SYNCED.name(), null);
        log.info("ingestion 落库成功, sourceRecordKey={}, targetInserted={}",
                sourceRecordKey, targetInserted);
        return new Result(targetInserted == 0 ? Outcome.DUPLICATE : Outcome.INSERTED,
                record.getId(), null);
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
