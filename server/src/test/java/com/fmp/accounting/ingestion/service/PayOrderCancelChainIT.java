package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.shared.support.TestDb;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P4-04 取消链路集成测试（逆向 v2 B 表 tgt_pay_order_cancel + PAY_ORDER_CANCEL 接口，
 * 真实 PostgreSQL：Docker Testcontainers 或本地 PG（{@code FMP_IT_LOCAL_PG=true}）。
 *
 * <p>覆盖（任务包 04 DoD）：取消报文接入全链路（导入取消配置包 → HMAC 推送 → 同步）+
 * 业务防重（同报文重推 DUPLICATE 不重复写目标）+ 归期固定（accounting_date = cancel_date，
 * 红线 8 无 now()）+ A 表无任何变更断言（tgt_pay_order 与 target_record PAY_ORDER 行
 * 推送前后逐行一致）+ 取消先于正向到达（B 表独立写入）+ 同一原单重复取消（两笔取消单
 * 同 orderNo 均写入，防重归会计域先到先得）。
 *
 * <p>业务键随机基数（cancelBizNo/orderNo 随机后缀）保证多次执行互不影响。
 */
@SpringBootTest(properties = {
        "fmp.job.worker.enabled=false",
        "fmp.job.scheduler.enabled=false"})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.PayOrderCancelChainIT#isAvailable",
        disabledReason = "本机无 Docker 且未启用 FMP_IT_LOCAL_PG，跳过取消链路集成测试")
class PayOrderCancelChainIT {

    private static final String CLIENT_ID = "it-pay-order-cancel-client";
    private static final String SECRET = "{{SECRET_1k9wzq7m}}";
    private static final String INTERFACE_CODE = "PAY_ORDER_CANCEL";
    private static final String INTERFACE_DEF_CODE = "PAY_ORDER_CANCEL";
    private static final String RULE_CODE = "PAY_ORDER_CANCEL_DEFAULT";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static PostgreSQLContainer<?> postgres;

    @AfterAll
    static void stopContainer() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    static boolean isAvailable() {
        return useLocalPg() || dockerAvailable();
    }

    private static boolean useLocalPg() {
        return "true".equalsIgnoreCase(System.getenv("FMP_IT_LOCAL_PG"));
    }

    private static boolean dockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        // Flyway enabled：表结构由迁移链保证（V28 B 表随链建立）；迁移幂等由 IF NOT EXISTS 兜底
        if (useLocalPg()) {
            TestDb.apply(r);
        } else {
            ensureContainer();
            r.add("spring.datasource.url", postgres::getJdbcUrl);
            r.add("spring.datasource.username", postgres::getUsername);
            r.add("spring.datasource.password", postgres::getPassword);
        }
        r.add("iam.upstream.clients." + CLIENT_ID, () -> SECRET);
        r.add("iam.upstream.client-interfaces." + CLIENT_ID, () -> INTERFACE_CODE);
    }

    /**
     * 容器幂等懒启动（标准 Testcontainers 模式）：本类为 PER_CLASS 生命周期，测试实例创建
     * （触发 Spring 上下文加载与 {@code @DynamicPropertySource props()} 执行）先于 {@code @BeforeAll}——
     * 容器若在 {@code @BeforeAll} 启动，props() 内 {@code postgres::getJdbcUrl} 方法引用
     * 对 null 接收器立即 NPE（CI run 45023082732 "Application run failed"）。
     * 懒启动保证 props() 执行时容器已就绪；仓库其余容器 IT 均为默认 PER_METHOD 生命周期
     * （@BeforeAll 先于实例创建），容器在 @BeforeAll 启动的模式已由 CI 实跑验证，不受此缺陷影响。
     */
    private static synchronized void ensureContainer() {
        if (postgres == null) {
            postgres = new PostgreSQLContainer<>("postgres:16-alpine");
            postgres.start();
        }
    }

    /** 配置包目录（surefire 工作目录 = server/，回退仓库根） */
    private static Path packageDir() {
        for (Path candidate : List.of(Paths.get("../config/pay-order"), Paths.get("config/pay-order"))) {
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("配置包目录不存在：config/pay-order（在仓库根下）");
    }

    @BeforeAll
    void importCancelPackageOnce() throws Exception {
        // 全类共享一次导入（首次 IMPORTED / 上次运行遗留 SKIPPED 均合法）
        String body = "{\"interfaceTemplate\":" + Files.readString(packageDir().resolve("interface-cancel.json"), StandardCharsets.UTF_8).trim()
                + ",\"dataRule\":" + Files.readString(packageDir().resolve("data-rule-cancel.json"), StandardCharsets.UTF_8).trim() + "}";
        mvc.perform(post("/api/v1/ingestion/config-packages/import")
                        .with(user("admin")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objects[0].code").value(INTERFACE_DEF_CODE))
                .andExpect(jsonPath("$.objects[0].status").value(org.hamcrest.Matchers.anyOf(
                        org.hamcrest.Matchers.is("IMPORTED"), org.hamcrest.Matchers.is("SKIPPED"))))
                .andExpect(jsonPath("$.objects[1].code").value(RULE_CODE))
                .andExpect(jsonPath("$.objects[1].status").value(org.hamcrest.Matchers.anyOf(
                        org.hamcrest.Matchers.is("IMPORTED"), org.hamcrest.Matchers.is("SKIPPED"))));
    }

    // ===== 取消报文接入：跨月取消 → B 表三字段 + 归期 = cancel_date + A 表零变更 =====

    @Test
    void 取消报文接入_跨月取消_B表三字段_归期等于取消日期() throws Exception {
        // 推送前 A 表快照（tgt_pay_order 全行 + target_record 中 PAY_ORDER 行）
        List<Map<String, Object>> aTableBefore = jdbcTemplate.queryForList(
                "SELECT * FROM tgt_pay_order ORDER BY target_id");
        List<Map<String, Object>> aControlBefore = jdbcTemplate.queryForList(
                "SELECT * FROM target_record WHERE target_type = 'PAY_ORDER' ORDER BY id");

        String suffix = randomSuffix();
        String body = sample("samples/pay-order-cancel-cross-month.json")
                .replaceAll("CANCEL-DEMO-", "CANCEL-DEMO-" + suffix)
                .replaceAll("PAY-DEMO-0001", "PAY-DEMO-" + suffix + "0001");
        String resp = mvc.perform(signedPost(body, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andReturn().getResponse().getContentAsString();

        String cancelBizNo = "CANCEL-DEMO-" + suffix + "0001";
        // 控制记录：target_type=B 表类型、biz_no=取消单号、归期=取消日期（跨月 2026-12-05）
        Map<String, Object> target = jdbcTemplate.queryForMap(
                "SELECT * FROM target_record WHERE source_record_key = ?", cancelBizNo);
        assertThat(target.get("target_type")).isEqualTo("PAY_ORDER_CANCEL");
        assertThat(target.get("biz_no")).isEqualTo(cancelBizNo);
        assertThat(String.valueOf(target.get("accounting_date"))).as("归期固定取 cancel_date").isEqualTo("2026-12-05");
        assertThat(target.get("accounting_status")).isEqualTo("NEW");
        // B 表扩展行：最小三字段
        Map<String, Object> cancelRow = jdbcTemplate.queryForMap(
                "SELECT * FROM tgt_pay_order_cancel WHERE target_id = ?", target.get("id"));
        assertThat(cancelRow.get("cancel_biz_no")).isEqualTo(cancelBizNo);
        assertThat(cancelRow.get("order_no")).isEqualTo("PAY-DEMO-" + suffix + "0001");
        assertThat(String.valueOf(cancelRow.get("cancel_date"))).isEqualTo("2026-12-05");

        // A 表无任何变更断言：取消报文推送后逐行一致
        assertThat(jdbcTemplate.queryForList("SELECT * FROM tgt_pay_order ORDER BY target_id"))
                .as("tgt_pay_order 不因取消报文发生任何变更").isEqualTo(aTableBefore);
        assertThat(jdbcTemplate.queryForList(
                "SELECT * FROM target_record WHERE target_type = 'PAY_ORDER' ORDER BY id"))
                .as("A 表控制记录不因取消报文发生任何变更").isEqualTo(aControlBefore);
    }

    // ===== 防重：同报文重推（新幂等键）→ 行级 DUPLICATE，目标不重复 =====

    @Test
    void 同报文重推_业务键DUPLICATE_目标不重复写入() throws Exception {
        String suffix = randomSuffix();
        String body = sample("samples/pay-order-cancel-cross-month.json")
                .replaceAll("CANCEL-DEMO-", "CANCEL-DEMO-" + suffix)
                .replaceAll("PAY-DEMO-0001", "PAY-DEMO-" + suffix + "0001");
        mvc.perform(signedPost(body, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"));
        String cancelBizNo = "CANCEL-DEMO-" + suffix + "0001";

        // 同业务键同报文重推（新幂等键）→ 业务级 DUPLICATE 不重复写目标
        mvc.perform(signedPost(body, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.records[0].status").value("DUPLICATE"));
        Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE source_record_key = ?", Integer.class, cancelBizNo);
        assertThat(targetCount).as("防重：目标不重复写入").isEqualTo(1);
        Integer extCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM tgt_pay_order_cancel tpoc JOIN target_record tr ON tr.id = tpoc.target_id "
                        + "WHERE tr.source_record_key = ?", Integer.class, cancelBizNo);
        assertThat(extCount).as("防重：B 表扩展行不重复写入").isEqualTo(1);
    }

    // ===== 取消先于正向到达：B 表独立写入，不依赖 A 表存在 =====

    @Test
    void 取消先于正向到达_B表独立写入() throws Exception {
        String suffix = randomSuffix();
        String body = sample("samples/pay-order-cancel-before-forward.json")
                .replaceAll("CANCEL-DEMO-", "CANCEL-DEMO-" + suffix)
                .replaceAll("PAY-DEMO-AFTER", "PAY-DEMO-AFTER-" + suffix);
        mvc.perform(signedPost(body, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"));
        String cancelBizNo = "CANCEL-DEMO-" + suffix + "0002";
        Map<String, Object> target = jdbcTemplate.queryForMap(
                "SELECT tr.accounting_date, tpoc.order_no FROM target_record tr "
                        + "JOIN tgt_pay_order_cancel tpoc ON tpoc.target_id = tr.id "
                        + "WHERE tr.source_record_key = ?", cancelBizNo);
        assertThat(target.get("order_no")).isEqualTo("PAY-DEMO-AFTER-" + suffix);
        assertThat(String.valueOf(target.get("accounting_date"))).isEqualTo("2026-12-01");
        // 原单不存在（取消先于正向）：数据层不做 A/B 关联校验，B 照常写入
        Integer forwardCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE target_type = 'PAY_ORDER' AND biz_no = ?",
                Integer.class, "PAY-DEMO-AFTER-" + suffix);
        assertThat(forwardCount).as("取消先于正向：正向记录尚不存在").isZero();
    }

    // ===== 同一原单重复取消：两笔取消单同 orderNo 均写入（防重归会计域） =====

    @Test
    void 同一原单重复取消_两笔取消单均写入() throws Exception {
        String suffix = randomSuffix();
        String body = sample("samples/pay-order-cancel-duplicate.json")
                .replaceAll("CANCEL-DEMO-", "CANCEL-DEMO-" + suffix)
                .replaceAll("PAY-DEMO-0001", "PAY-DEMO-" + suffix + "0001");
        mvc.perform(signedPost(body, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.records[0].status").value("VALIDATED"))
                .andExpect(jsonPath("$.records[1].status").value("VALIDATED"))
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"));
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM tgt_pay_order_cancel WHERE order_no = ?",
                Integer.class, "PAY-DEMO-" + suffix + "0001");
        assertThat(rows).as("同一原单两笔取消单均写入 B 表（会计域先到先得防重归包 06/10）").isEqualTo(2);
    }

    // ===== 辅助 =====

    private static String randomSuffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    private String sample(String relative) throws Exception {
        return Files.readString(packageDir().resolve(relative), StandardCharsets.UTF_8);
    }

    private MockHttpServletRequestBuilder signedPost(String body, String idempotencyKey) {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST",
                "/api/v1/ingestion/" + INTERFACE_CODE + "/records", HmacSignatureService.sha256Hex(body.getBytes()));
        return post("/api/v1/ingestion/" + INTERFACE_CODE + "/records")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Client-Id", CLIENT_ID)
                .header("X-Timestamp", ts)
                .header("X-Nonce", nonce)
                .header("X-Signature", sig)
                .header("Idempotency-Key", idempotencyKey)
                .content(body);
    }
}
