package com.fmp.accounting.ingestion.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fmp.accounting.ingestion.domain.IngestRequest;
import com.fmp.accounting.ingestion.domain.InterfaceHeader;
import com.fmp.accounting.ingestion.domain.InterfaceLine;
import com.fmp.accounting.ingestion.domain.TargetRecord;
import com.fmp.accounting.ingestion.domain.TgtPayOrder;
import com.fmp.accounting.ingestion.infra.IngestRequestMapper;
import com.fmp.accounting.ingestion.infra.InterfaceHeaderMapper;
import com.fmp.accounting.ingestion.infra.InterfaceLineMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordMapper;
import com.fmp.accounting.ingestion.infra.TgtPayOrderMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * K1 消费落库服务（P3-03 重塑后）：消费上游报文 → 接口事实三表 → 目标层（控制 + 业务扩展）。
 *
 * <p>落库链：{@code ingest_request}（请求级）→ {@code interface_header}（头）→
 * {@code interface_line}（行，业务防重锚点）→ {@code target_record} + {@code tgt_pay_order}。
 *
 * <p>防重（§8.2 幂等层级）：
 * <ul>
 *   <li>业务级：行前置检查 + {@code (interface_code, source_record_key)} 唯一索引兜底——
 *       重复投递不重复入库（接口/目标事实均不重复）；</li>
 *   <li>请求级：Kafka 合成定位键 {@code KAFKA|topic|partition|offset} 部分唯一索引兜底，
 *       拦截前置检查与插入之间的并发重投（HTTPS Idempotency-Key 由 P3-04 接入）。</li>
 * </ul>
 *
 * <p>事务内终态直写：请求/头/行以最终状态一次落库（同一本地事务，中间态不可观测，§8.3）；
 * 目标同步失败整体回滚。验证流水线化（RECEIVED→VALIDATED 分阶段落库）由 P3-05 接管。
 *
 * <p>红线：金额解析为 {@link BigDecimal}（NUMERIC(28,2)），拒绝浮点；Kafka 仅作上游接入
 * 接收通道，不扩入账务强一致路径。
 */
@Service
public class IngestionConsumeService {

    private static final Logger log = LoggerFactory.getLogger(IngestionConsumeService.class);

    /** 处理结果：INSERTED 首次落库 / DUPLICATE 重复被唯一键拦截 / REJECTED 校验失败 */
    public enum Outcome {INSERTED, DUPLICATE, REJECTED}

    public record Result(Outcome outcome, Long requestId, String error) {
    }

    private final IngestRequestMapper requestMapper;
    private final InterfaceHeaderMapper headerMapper;
    private final InterfaceLineMapper lineMapper;
    private final TargetRecordMapper targetMapper;
    private final TgtPayOrderMapper payOrderMapper;
    private final ObjectMapper objectMapper;

    public IngestionConsumeService(IngestRequestMapper requestMapper,
                                   InterfaceHeaderMapper headerMapper,
                                   InterfaceLineMapper lineMapper,
                                   TargetRecordMapper targetMapper,
                                   TgtPayOrderMapper payOrderMapper,
                                   ObjectMapper objectMapper) {
        this.requestMapper = requestMapper;
        this.headerMapper = headerMapper;
        this.lineMapper = lineMapper;
        this.targetMapper = targetMapper;
        this.payOrderMapper = payOrderMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 消费一条上游报文（JSON 文本，结构对齐 §10.2：信封字段 + 业务字段，P1 演示为单记录扁平报文）。
     *
     * <p>报文示例：
     * <pre>{@code {"sourceSystem":"PAYMENT","interfaceCode":"PAY_ORDER",
     * "bizNo":"PAY20261101001","transDate":"2026-11-01","amount":"1000.00","direction":"PAY"}}</pre>
     *
     * @param payloadJson 原始报文 JSON 文本
     * @param topic       Kafka topic（消费定位元数据）
     * @param partition    Kafka 分区
     * @param offset      Kafka offset
     * @return 处理结果（requestId 为本次落库的 ingest_request ID）
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Result consume(String payloadJson, String topic, int partition, long offset) {
        // 1. 报文解析（§11.3：一次性返回完整不符合项；无信封字段无法归属接口，不落事实，仅留消费日志。
        //    请求级失败留痕随 P3-04 HTTPS 接入补齐）
        JsonNode node;
        try {
            node = objectMapper.readTree(payloadJson);
        } catch (Exception e) {
            log.warn("ingestion 报文非合法 JSON, topic={}, partition={}, offset={}", topic, partition, offset);
            return new Result(Outcome.REJECTED, null, "报文非合法 JSON");
        }
        String sourceSystem = text(node, "sourceSystem");
        String interfaceCode = text(node, "interfaceCode");
        if (isBlank(sourceSystem) || isBlank(interfaceCode)) {
            log.warn("ingestion 报文缺少信封字段, topic={}, partition={}, offset={}, sourceSystem={}, interfaceCode={}",
                    topic, partition, offset, sourceSystem, interfaceCode);
            return new Result(Outcome.REJECTED, null, "sourceSystem/interfaceCode 必输");
        }

        // 2. 字段校验（P1 演示字段集；按接口定义驱动的一次性完整错误明细由 P3-05 接管）
        String bizNo = text(node, "bizNo");
        StringBuilder errors = new StringBuilder();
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

        // 3. 业务唯一键（§8.2；组合规则 P3-01/P3-02 接管。缺 bizNo 的失败报文用消费定位合成留痕键）
        String sourceRecordKey = isBlank(bizNo)
                ? "INVALID|" + topic + "|" + partition + "|" + offset
                : InterfaceLine.buildSourceRecordKey(sourceSystem, interfaceCode, bizNo);

        // 4. 业务级防重前置检查（重复投递不重复入库；并发窗口由唯一索引兜底，冲突走请求级幂等拦截）
        if (lineMapper.findByInterfaceAndKey(interfaceCode, sourceRecordKey) != null) {
            log.info("ingestion 重复投递被业务唯一键拦截, sourceRecordKey={}", sourceRecordKey);
            return new Result(Outcome.DUPLICATE, null, "source_record_key 已存在");
        }

        // 5. 请求级事实（Kafka 合成定位键；请求级幂等唯一索引兜底并发重投）
        IngestRequest request = new IngestRequest();
        request.setSourceSystem(sourceSystem);
        request.setInterfaceCode(interfaceCode);
        request.setIdempotencyKey(IngestRequest.kafkaIdempotencyKey(topic, partition, offset));
        request.setPayload(payloadJson);
        request.setKafkaTopic(topic);
        request.setKafkaPartition(partition);
        request.setKafkaOffset(offset);
        boolean rejected = errors.length() > 0;
        request.setStatus(rejected
                ? IngestRequest.Status.REJECTED.name()
                : IngestRequest.Status.SYNCED.name());
        request.setErrorMessage(rejected ? errors.toString() : null);
        if (requestMapper.insertOnConflictDoNothing(request) == 0) {
            log.info("ingestion 并发重投被请求级幂等键拦截, idempotencyKey={}", request.getIdempotencyKey());
            return new Result(Outcome.DUPLICATE, null, "请求级幂等键已存在");
        }
        String payloadHash = requestMapper.findPayloadHash(request.getId());

        // 6. 业务头 + 记录行（头值 = 信封字段；行值 = 报文剔除信封字段，§7.3 规范化值）
        InterfaceHeader header = new InterfaceHeader();
        header.setRequestId(request.getId());
        header.setInterfaceCode(interfaceCode);
        header.setSourceSystem(sourceSystem);
        header.setHeaderValues(envelopeValues(sourceSystem, interfaceCode));
        header.setStatus(request.getStatus());
        header.setErrorMessage(rejected ? errors.toString() : null);
        headerMapper.insert(header);

        InterfaceLine line = new InterfaceLine();
        line.setHeaderId(header.getId());
        line.setInterfaceCode(interfaceCode);
        line.setLineNo(1);
        line.setBizNo(bizNo);
        line.setSourceRecordKey(sourceRecordKey);
        line.setLinePayload(payloadJson);
        line.setLineValues(lineValues(node));
        line.setStatus(request.getStatus());
        line.setErrorMessage(rejected ? errors.toString() : null);
        if (lineMapper.insertOnConflictDoNothing(line) == 0) {
            // 前置检查与插入之间的并发兜底（不同消息同业务键）；事务回滚由 DUPLICATE 返回前的
            // 状态一致性保证——请求/头为本次投递事实，行冲突则整体不再写目标层
            log.info("ingestion 行唯一键并发兜底, sourceRecordKey={}", sourceRecordKey);
            return new Result(Outcome.DUPLICATE, null, "source_record_key 已存在");
        }

        // 7. 校验失败到此为止（REJECTED 留痕完成，§11.3 定位到记录和字段）
        if (rejected) {
            log.info("ingestion 校验失败落 REJECTED, sourceRecordKey={}, errors={}", sourceRecordKey, errors);
            return new Result(Outcome.REJECTED, request.getId(), errors.toString());
        }

        // 8. 目标层同步（同事务：控制记录 + PAY_ORDER 业务扩展；§7.6 目标防重唯一键兜底）
        TargetRecord target = new TargetRecord();
        target.setTargetType(interfaceCode);
        target.setBizNo(bizNo);
        target.setAccountingDate(transDate);
        target.setAccountingStatus("NEW");
        target.setSourceLineId(line.getId());
        target.setSourceRecordKey(sourceRecordKey);
        target.setSourceVersion(1);
        target.setSourcePayloadHash(payloadHash);
        if (targetMapper.insertOnConflictDoNothing(target) == 0) {
            log.info("ingestion 目标防重兜底, sourceRecordKey={}", sourceRecordKey);
            return new Result(Outcome.DUPLICATE, request.getId(), "目标记录已存在");
        }
        TgtPayOrder payOrder = new TgtPayOrder();
        payOrder.setTargetId(target.getId());
        payOrder.setTransDate(transDate);
        payOrder.setAmount(amount);
        payOrder.setDirection(direction);
        payOrderMapper.insert(payOrder);

        log.info("ingestion 落库成功, sourceRecordKey={}, requestId={}", sourceRecordKey, request.getId());
        return new Result(Outcome.INSERTED, request.getId(), null);
    }

    /** 头规范化值：信封字段 sourceSystem/interfaceCode（§10.2） */
    private String envelopeValues(String sourceSystem, String interfaceCode) {
        ObjectNode values = objectMapper.createObjectNode();
        values.put("sourceSystem", sourceSystem);
        values.put("interfaceCode", interfaceCode);
        return values.toString();
    }

    /** 行规范化值：报文剔除信封字段（业务字段原值透传；类型规范化由 P3-05 按接口定义执行） */
    private String lineValues(JsonNode node) {
        ObjectNode values = objectMapper.createObjectNode();
        node.fields().forEachRemaining(e -> {
            if (!"sourceSystem".equals(e.getKey()) && !"interfaceCode".equals(e.getKey())) {
                values.set(e.getKey(), e.getValue());
            }
        });
        return values.toString();
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
