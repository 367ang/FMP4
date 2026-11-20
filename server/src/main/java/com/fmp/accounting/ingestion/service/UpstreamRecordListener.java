package com.fmp.accounting.ingestion.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.ingestion.domain.IngestRequest;
import com.fmp.accounting.ingestion.service.UpstreamRecordService.KafkaLocator;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TraceContext;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 上游报文 Kafka 监听器（K1 通道；P3-W4-10 / issue #14 统一管线改造）。
 *
 * <p>消费消息 → 组装与 HTTPS 完全一致的调用进入统一接入管线（不复制验证/同步/防重实现）：
 * 消息信封 = HTTPS 请求体结构（{@code {"sourceSystem":..,"interfaceCode":..,"header":{..},"records":[..]}}，
 * 多 {@code interfaceCode} 信封字段用于路由归属），以
 * {@link UpstreamRecordService#receive(String, String, byte[], KafkaLocator)} 落库——
 * 幂等键 = Kafka 合成定位键 {@code KAFKA|topic|partition|offset}（重复投递同 offset 即同键，
 * receive 幂等四态自动拦截），topic/partition/offset 写入 ingest_request 的 kafka_* 列。
 * 接收成功后与 HTTPS Controller 同款挂接 {@link TargetSyncService#syncBatch}
 * （同一同步服务、同一固定 release_id 与防覆盖语义）。
 *
 * <p>at-least-once 语义与 ack 决策表（数据库事务成功后才确认消费位点）：
 * <table border="1">
 *   <tr><th>场景</th><th>处理</th><th>ack</th></tr>
 *   <tr><td>接收成功（VALIDATED）</td><td>syncBatch 同步目标层（业务终态 SYNCED/DUPLICATE/部分 SYNC_FAILED）</td><td>同步完成后 ack</td></tr>
 *   <tr><td>整批无有效行（REJECTED 已留痕）</td><td>业务拒绝，留痕已提交不重投（毒丸防护）</td><td>ack</td></tr>
 *   <tr><td>幂等重放（同 offset 重投）</td><td>首次结果重放；syncBatch 按请求状态门控跳过（首次未同步完则续跑）</td><td>ack</td></tr>
 *   <tr><td>业务拒绝（非 JSON/缺信封/接口不存在或未发布或停用/同键异报文）</td><td>receive 抛业务异常：终态语义，重投必然复现</td><td>ack</td></tr>
 *   <tr><td>系统异常（落库失败/同步抛非业务异常）</td><td>不 ack 抛出，Kafka 重投，唯一键兜底</td><td>不 ack</td></tr>
 * </table>
 *
 * <p>无效消息（非 JSON/缺信封）无法落痕：payload 列为 JSONB 须合法 JSON、sourceSystem/interfaceCode
 * 不可知——ack 丢弃并记 warn 日志（毒丸防护，不阻塞分区），不重投。
 *
 * <p>Kafka 仅作上游接入接收通道（AGENTS.md 技术栈红线），不承载账务强一致路径。
 */
@Component
public class UpstreamRecordListener {

    private static final Logger log = LoggerFactory.getLogger(UpstreamRecordListener.class);

    private final UpstreamRecordService upstreamRecordService;
    private final TargetSyncService targetSyncService;
    private final ObjectMapper objectMapper;

    public UpstreamRecordListener(UpstreamRecordService upstreamRecordService,
                                  TargetSyncService targetSyncService,
                                  ObjectMapper objectMapper) {
        this.upstreamRecordService = upstreamRecordService;
        this.targetSyncService = targetSyncService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = "${fmp.ingestion.kafka.topic:fmp.ingestion.pay-order}",
            groupId = "${fmp.ingestion.kafka.group:fmp-ingestion}",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void onMessage(ConsumerRecord<String, String> record, Acknowledgment ack) {
        // 消费侧也进入 trace 链路：消息头可透传 traceId，否则新生成（§12.3 日志可关联）
        String traceId = null;
        var header = record.headers().lastHeader(TraceContext.TRACE_ID_HEADER);
        if (header != null) {
            traceId = new String(header.value());
        }
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().replace("-", "");
        }
        TraceContext.putTraceId(traceId);
        try {
            String interfaceCode = extractInterfaceCode(record.value());
            if (interfaceCode == null) {
                // 非 JSON/缺接口码信封：无法归属接口，无法落痕（payload 为 JSONB 须合法 JSON）；
                // 业务终态 ack 丢弃，避免毒丸消息阻塞分区
                log.warn("K1 无效消息（非 JSON 或缺 interfaceCode 信封），ack 丢弃不重投, "
                                + "topic={}, partition={}, offset={}",
                        record.topic(), record.partition(), record.offset());
                ack.acknowledge();
                return;
            }
            String idempotencyKey = IngestRequest.kafkaIdempotencyKey(
                    record.topic(), record.partition(), record.offset());
            UpstreamRecordService.ReceiveOutcome outcome = upstreamRecordService.receive(
                    interfaceCode, idempotencyKey, record.value().getBytes(StandardCharsets.UTF_8),
                    new KafkaLocator(record.topic(), record.partition(), record.offset()));
            if (!outcome.replayed() && "REJECTED".equals(outcome.status())) {
                // 整批无有效行：REJECTED 留痕已提交，业务拒绝 ack（毒丸防护），不重投
                log.warn("K1 接收校验整批拒绝（已留痕）, batchId={}, topic={}, partition={}, offset={}",
                        outcome.batchId(), record.topic(), record.partition(), record.offset());
                ack.acknowledge();
                return;
            }
            // 与 HTTPS Controller 同款挂接：接收事务已提交，按已发布数据规则快照执行同步批；
            // 幂等重放（同 offset 重投）时 syncBatch 按请求状态门控跳过（首次已同步完，不重复写目标）
            TargetSyncService.SyncOutcome sync = targetSyncService.syncBatch(outcome.batchId());
            log.info("K1 接收并同步完成, batchId={}, status={}, syncStatus={}, topic={}, partition={}, offset={}",
                    outcome.batchId(), outcome.status(), sync.syncStatus(),
                    record.topic(), record.partition(), record.offset());
            ack.acknowledge();
        } catch (BizException e) {
            // 业务拒绝（接口不存在/未发布/停用、缺信封、同键异报文等）：终态语义重投必然复现，ack 毒丸防护
            log.warn("K1 业务拒绝，ack 不重投, code={}, message={}, topic={}, partition={}, offset={}",
                    e.getCode(), e.getMessage(), record.topic(), record.partition(), record.offset());
            ack.acknowledge();
        } catch (Exception e) {
            // 不 ack：at-least-once 重投，落库端幂等兜底
            log.error("K1 消费异常，等待重投, topic={}, partition={}, offset={}",
                    record.topic(), record.partition(), record.offset(), e);
            throw e;
        } finally {
            MDC.clear();
        }
    }

    /** 信封接口码提取（仅路由归属，验证与落库统一走 receive；非 JSON/缺码返回 null） */
    private String extractInterfaceCode(String payload) {
        try {
            JsonNode root = objectMapper.readTree(payload);
            JsonNode code = root.get("interfaceCode");
            if (code != null && code.isTextual() && !code.textValue().isBlank()) {
                return code.textValue();
            }
        } catch (Exception e) {
            // 非 JSON：由上层统一按无效消息处理
        }
        return null;
    }
}
