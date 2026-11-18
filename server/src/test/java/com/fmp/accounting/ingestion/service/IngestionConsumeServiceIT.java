package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.shared.support.TestDb;

import com.fmp.accounting.ingestion.domain.TargetRecord;
import com.fmp.accounting.ingestion.infra.IngestRequestMapper;
import com.fmp.accounting.ingestion.infra.InterfaceHeaderMapper;
import com.fmp.accounting.ingestion.infra.InterfaceLineMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordMapper;
import com.fmp.accounting.ingestion.infra.TgtPayOrderMapper;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * K1 消费落库集成测试（P3-03 重塑后：接口事实三表 + 目标层控制/业务扩展）。
 *
 * <p>运行模式：本机无 docker，直连本地真实 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code INGESTION_IT_LOCAL_PG=true} 启用；
 * CI 上的 Testcontainers 变体见 {@code PostgresContainerIT}（本机自动跳过）。
 *
 * <p>数据隔离：每个用例用 UUID 生成唯一 bizNo，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.IngestionConsumeServiceIT#isLocalPgEnabled",
        disabledReason = "未设置 INGESTION_IT_LOCAL_PG=true，跳过本地直连 PG 集成测试")
class IngestionConsumeServiceIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("INGESTION_IT_LOCAL_PG"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        // 测试不改表：V14 重塑链已由 flyway:migrate 落库；应用上下文 Flyway 保持 enabled 校验链
    }

    @Autowired
    private IngestionConsumeService consumeService;

    @Autowired
    private IngestRequestMapper requestMapper;

    @Autowired
    private InterfaceHeaderMapper headerMapper;

    @Autowired
    private InterfaceLineMapper lineMapper;

    @Autowired
    private TargetRecordMapper targetRecordMapper;

    @Autowired
    private TgtPayOrderMapper payOrderMapper;

    private String bizNo;
    private String payload;
    /** 每个用例独立的 Kafka offset 基数：模拟不同消息（同 offset 重投才是同一消息，§8.2 请求级幂等） */
    private long baseOffset;

    @BeforeEach
    void setUp() {
        bizNo = "PAY-IT-" + UUID.randomUUID();
        baseOffset = Math.abs(UUID.randomUUID().getLeastSignificantBits());
        payload = """
                {
                  "sourceSystem": "PAYMENT",
                  "interfaceCode": "PAY_ORDER",
                  "bizNo": "%s",
                  "transDate": "2026-11-01",
                  "amount": "1000.00",
                  "direction": "PAY"
                }
                """.formatted(bizNo);
    }

    @Test
    void 首次消费落库到接口事实与目标层() {
        long reqBefore = requestMapper.count();
        long headerBefore = headerMapper.count();
        long lineBefore = lineMapper.count();
        long targetBefore = targetRecordMapper.count();

        IngestionConsumeService.Result result = consumeService.consume(payload, "fmp.ingestion.pay-order", 0, baseOffset);

        assertThat(result.outcome()).isEqualTo(IngestionConsumeService.Outcome.INSERTED);
        assertThat(result.requestId()).isNotNull();

        String key = "PAYMENT|PAY_ORDER|" + bizNo;
        // 接口事实三表各 +1，状态 SYNCED
        assertThat(requestMapper.count()).isEqualTo(reqBefore + 1);
        assertThat(headerMapper.count()).isEqualTo(headerBefore + 1);
        assertThat(lineMapper.count()).isEqualTo(lineBefore + 1);
        assertThat(lineMapper.findByInterfaceAndKey("PAY_ORDER", key)).isNotNull();
        // 目标层：控制记录 + PAY_ORDER 业务扩展（金额/日期/方向强类型下沉）
        assertThat(targetRecordMapper.count()).isEqualTo(targetBefore + 1);
        TargetRecord target = targetRecordMapper.findBySourceRecordKey(key);
        assertThat(target.getBizNo()).isEqualTo(bizNo);
        assertThat(target.getAccountingDate().toString()).isEqualTo("2026-11-01");
        assertThat(target.getAccountingStatus()).isEqualTo("NEW");
        assertThat(target.getSourceVersion()).isEqualTo(1);
        assertThat(target.getSourcePayloadHash()).isNotBlank();
        assertThat(target.getSourceLineId()).isNotNull();
        var payOrder = payOrderMapper.findByTargetId(target.getId());
        assertThat(payOrder).isNotNull();
        assertThat(payOrder.getAmount()).isEqualByComparingTo("1000.00");
        assertThat(payOrder.getTransDate().toString()).isEqualTo("2026-11-01");
        assertThat(payOrder.getDirection()).isEqualTo("PAY");
    }

    @Test
    void 重复投递不重复入库_业务键与请求级幂等兜底() {
        String key = "PAYMENT|PAY_ORDER|" + bizNo;
        long reqBefore = requestMapper.count();
        long lineBefore = lineMapper.count();
        long targetBefore = targetRecordMapper.count();

        // 第一次投递
        IngestionConsumeService.Result first = consumeService.consume(payload, "fmp.ingestion.pay-order", 0, baseOffset);
        // 同 offset 重投：请求级幂等键（KAFKA|topic|partition|offset）拦截
        IngestionConsumeService.Result sameOffset = consumeService.consume(payload, "fmp.ingestion.pay-order", 0, baseOffset);
        // 不同 offset 重投（模拟重平衡/重试后不同消费位置）：业务唯一键前置检查拦截
        IngestionConsumeService.Result second = consumeService.consume(payload, "fmp.ingestion.pay-order", 0, baseOffset + 1);
        IngestionConsumeService.Result third = consumeService.consume(payload, "fmp.ingestion.pay-order", 0, baseOffset + 2);

        assertThat(first.outcome()).isEqualTo(IngestionConsumeService.Outcome.INSERTED);
        assertThat(sameOffset.outcome()).isEqualTo(IngestionConsumeService.Outcome.DUPLICATE);
        assertThat(second.outcome()).isEqualTo(IngestionConsumeService.Outcome.DUPLICATE);
        assertThat(third.outcome()).isEqualTo(IngestionConsumeService.Outcome.DUPLICATE);

        // 请求/行/目标各只新增 1 条（重复投递不重复入库）
        assertThat(requestMapper.count()).isEqualTo(reqBefore + 1);
        assertThat(lineMapper.count()).isEqualTo(lineBefore + 1);
        assertThat(targetRecordMapper.count()).isEqualTo(targetBefore + 1);
        assertThat(lineMapper.findByInterfaceAndKey("PAY_ORDER", key)).isNotNull();
        assertThat(targetRecordMapper.findBySourceRecordKey(key)).isNotNull();
    }

    @Test
    void 校验失败落REJECTED且不写目标层() {
        String badPayload = """
                {"sourceSystem":"PAYMENT","interfaceCode":"PAY_ORDER","bizNo":"%s","amount":"abc"}
                """.formatted(bizNo);
        long targetBefore = targetRecordMapper.count();

        IngestionConsumeService.Result result = consumeService.consume(badPayload, "fmp.ingestion.pay-order", 0, baseOffset + 9);

        assertThat(result.outcome()).isEqualTo(IngestionConsumeService.Outcome.REJECTED);
        assertThat(result.error()).contains("transDate").contains("amount");
        // 校验失败不进入目标层
        assertThat(targetRecordMapper.count()).isEqualTo(targetBefore);
    }

    @Test
    void 金额以BigDecimal精确落库_无浮点误差() {
        String precise = """
                {
                  "sourceSystem": "PAYMENT",
                  "interfaceCode": "PAY_ORDER",
                  "bizNo": "%s",
                  "transDate": "2026-11-14",
                  "amount": "0.10",
                  "direction": "PAY"
                }
                """.formatted(bizNo);
        consumeService.consume(precise, "fmp.ingestion.pay-order", 0, baseOffset);

        var target = targetRecordMapper.findBySourceRecordKey("PAYMENT|PAY_ORDER|" + bizNo);
        var payOrder = payOrderMapper.findByTargetId(target.getId());
        // 0.1 精确表示（NUMERIC(28,2)），非浮点 0.1000000000000000055511151231257827
        assertThat(payOrder.getAmount()).isEqualByComparingTo("0.10");
        assertThat(payOrder.getAmount().toPlainString()).isEqualTo("0.10");
    }
}
