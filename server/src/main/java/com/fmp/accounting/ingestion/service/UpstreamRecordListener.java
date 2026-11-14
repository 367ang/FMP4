package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.shared.support.TraceContext;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 上游报文 Kafka 监听器（P1-08-c / K1 通道）。
 *
 * <p>at-least-once 语义：业务落库成功后才手动 ack（提交 offset）；处理失败不 ack，
 * 由 Kafka 重投，落库端以 {@code source_record_key} 唯一键兜底防重——重复投递不重复入目标层。
 *
 * <p>Kafka 仅作上游接入接收通道（AGENTS.md 技术栈红线），不承载账务强一致路径。
 */
@Component
public class UpstreamRecordListener {

    private static final Logger log = LoggerFactory.getLogger(UpstreamRecordListener.class);

    private final IngestionConsumeService consumeService;

    public UpstreamRecordListener(IngestionConsumeService consumeService) {
        this.consumeService = consumeService;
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
            IngestionConsumeService.Result result = consumeService.consume(
                    record.value(), record.topic(), record.partition(), record.offset());
            switch (result.outcome()) {
                case INSERTED -> log.info("K1 落库 INSERTED, sourceRecordId={}", result.sourceRecordId());
                case DUPLICATE -> log.info("K1 重复投递忽略（唯一键兜底）, offset={}", record.offset());
                case REJECTED -> log.warn("K1 校验失败, offset={}, error={}", record.offset(), result.error());
            }
            // 校验失败属业务拒绝（已留痕），同样 ack，避免毒丸消息阻塞分区；
            // 只有系统异常（落库失败等）才不 ack，等待重投由唯一键兜底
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
}
