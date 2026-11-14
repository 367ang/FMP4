package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.infra.IngestionSourceRecordMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordMapper;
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
 * K1 消费落库集成测试（P1-08-c DoD：at-least-once + 唯一键兜底；重复投递不重复入目标层）。
 *
 * <p>运行模式：本机无 docker，直连本地真实 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code INGESTION_IT_LOCAL_PG=true} 启用；
 * CI 上的 Testcontainers 变体见 {@code TestcontainersPostgresIT}（本机自动跳过）。
 *
 * <p>数据隔离：每个用例用 UUID 生成唯一 bizNo，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.IngestionConsumeServiceLocalIT#isLocalPgEnabled",
        disabledReason = "未设置 INGESTION_IT_LOCAL_PG=true，跳过本地直连 PG 集成测试")
class IngestionConsumeServiceLocalIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("INGESTION_IT_LOCAL_PG"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        // 测试不改表：V6 已由 flyway:migrate 落库；应用上下文 Flyway 保持 enabled 校验链
    }

    @Autowired
    private IngestionConsumeService consumeService;

    @Autowired
    private IngestionSourceRecordMapper sourceRecordMapper;

    @Autowired
    private TargetRecordMapper targetRecordMapper;

    private String bizNo;
    private String payload;

    @BeforeEach
    void setUp() {
        bizNo = "PAY-IT-" + UUID.randomUUID();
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
    void 首次消费落库到接收层与目标层() {
        IngestionConsumeService.Result result = consumeService.consume(payload, "fmp.ingestion.pay-order", 0, 1L);

        assertThat(result.outcome()).isEqualTo(IngestionConsumeService.Outcome.INSERTED);
        assertThat(result.sourceRecordId()).isNotNull();

        String key = "PAYMENT|PAY_ORDER|" + bizNo;
        var source = sourceRecordMapper.findBySourceRecordKey(key);
        assertThat(source).isNotNull();
        assertThat(source.getStatus()).isEqualTo("SYNCED");

        var target = targetRecordMapper.findBySourceRecordKey(key);
        assertThat(target).isNotNull();
        assertThat(target.getBizNo()).isEqualTo(bizNo);
        assertThat(target.getAmount()).isEqualByComparingTo("1000.00");
        assertThat(target.getAccountingStatus()).isEqualTo("NEW");
    }

    @Test
    void 重复投递不重复入目标层_唯一键兜底() {
        String key = "PAYMENT|PAY_ORDER|" + bizNo;
        long sourceBefore = sourceRecordMapper.count();
        long targetBefore = targetRecordMapper.count();

        // 第一次投递
        IngestionConsumeService.Result first = consumeService.consume(payload, "fmp.ingestion.pay-order", 0, 1L);
        // at-least-once 重投（不同 offset，模拟重平衡/重试）
        IngestionConsumeService.Result second = consumeService.consume(payload, "fmp.ingestion.pay-order", 0, 2L);
        IngestionConsumeService.Result third = consumeService.consume(payload, "fmp.ingestion.pay-order", 0, 3L);

        assertThat(first.outcome()).isEqualTo(IngestionConsumeService.Outcome.INSERTED);
        assertThat(second.outcome()).isEqualTo(IngestionConsumeService.Outcome.DUPLICATE);
        assertThat(third.outcome()).isEqualTo(IngestionConsumeService.Outcome.DUPLICATE);

        // 接收层与目标层各只新增 1 条（重复投递被唯一键拦截）
        assertThat(sourceRecordMapper.count()).isEqualTo(sourceBefore + 1);
        assertThat(targetRecordMapper.count()).isEqualTo(targetBefore + 1);
        assertThat(sourceRecordMapper.findBySourceRecordKey(key)).isNotNull();
        assertThat(targetRecordMapper.findBySourceRecordKey(key)).isNotNull();
    }

    @Test
    void 校验失败落REJECTED且不写目标层() {
        String badPayload = """
                {"sourceSystem":"PAYMENT","interfaceCode":"PAY_ORDER","bizNo":"%s","amount":"abc"}
                """.formatted(bizNo);
        long targetBefore = targetRecordMapper.count();

        IngestionConsumeService.Result result = consumeService.consume(badPayload, "fmp.ingestion.pay-order", 0, 9L);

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
        consumeService.consume(precise, "fmp.ingestion.pay-order", 0, 1L);

        var target = targetRecordMapper.findBySourceRecordKey("PAYMENT|PAY_ORDER|" + bizNo);
        // 0.1 精确表示（NUMERIC(28,2)），非浮点 0.1000000000000000055511151231257827
        assertThat(target.getAmount()).isEqualByComparingTo("0.10");
        assertThat(target.getAmount().toPlainString()).isEqualTo("0.10");
    }
}
