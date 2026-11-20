package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.shared.support.TestDb;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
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

import java.math.BigDecimal;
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
 * PAY_ORDER 演示配置包集成测试（P3-11 / issue #15 验收 3/4，直连本地真实 PG + Redis）。
 *
 * <p>运行模式：环境变量 {@code INGESTION_JOB_IT_LOCAL=true} 启用。验证对象为仓库静态
 * 配置包 {@code config/pay-order/}（跨运行幂等：导入 SKIPPED 不覆盖已发布版本）。
 *
 * <p>覆盖：重复导入（第二次全 SKIPPED、已发布版本不覆盖）、篡改哈希拒绝（422）、
 * 导入后 HMAC 推送全链路 E2E（导入 → 推送正常/异常/历史样本 → 三表 + 目标断言 +
 * 错误定位 + 归期 + 重复推送防重）。业务键随机基数（bizNo 随机后缀）保证多次执行互不影响；
 * 推送样本前将报文 bizNo 替换为随机值（业务键唯一性隔离，配置包哈希不受影响）。
 */
@SpringBootTest(properties = {
        "fmp.job.worker.enabled=false",
        "fmp.job.scheduler.enabled=false"})
@AutoConfigureMockMvc
@Tag(TestTags.LOCAL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIf(value = "com.fmp.accounting.ingestion.api.ConfigPackageIT#isLocalItEnabled",
        disabledReason = "未设置 INGESTION_JOB_IT_LOCAL=true，跳过配置包集成测试")
class ConfigPackageIT {

    private static final String CLIENT_ID = "it-config-package-client";
    private static final String SECRET = "{{SECRET_e3uhrqih}}";
    private static final String PACKAGE_CODE = "PAY_ORDER";
    private static final String RULE_CODE = "PAY_ORDER_DEFAULT";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 配置包目录（surefire 工作目录 = server/，回退仓库根） */
    private static Path packageDir() {
        for (Path candidate : List.of(Paths.get("../config/pay-order"), Paths.get("config/pay-order"))) {
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("配置包目录不存在：config/pay-order（在仓库根下）");
    }

    static boolean isLocalItEnabled() {
        return "true".equalsIgnoreCase(System.getenv("INGESTION_JOB_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
        r.add("iam.upstream.clients." + CLIENT_ID, () -> SECRET);
        r.add("iam.upstream.client-interfaces." + CLIENT_ID, () -> PACKAGE_CODE);
    }

    @BeforeAll
    void importPackageOnce() throws Exception {
        // 全类共享一次导入（首次 IMPORTED / 上次运行遗留 SKIPPED 均合法），全链路用例直接推送
        importPackage(packageJson());
    }

    // ===== 重复导入：第二次全 SKIPPED 不覆盖已发布版本 =====

    @Test
    void 配置包重复导入_第二次全SKIPPED不覆盖已发布版本() throws Exception {
        assertThat(requestStatusAny()).as("配置包对象在库（已发布）").isTrue();
        long versionsBefore = interfaceVersionCount();
        long releasesBefore = ruleReleaseCount();

        String body = mvc.perform(post("/api/v1/ingestion/config-packages/import")
                        .with(user("admin")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(packageJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objects[0].code").value(PACKAGE_CODE))
                .andExpect(jsonPath("$.objects[0].status").value("SKIPPED"))
                .andExpect(jsonPath("$.objects[1].code").value(RULE_CODE))
                .andExpect(jsonPath("$.objects[1].status").value("SKIPPED"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("跳过不覆盖");

        assertThat(interfaceVersionCount()).as("接口已发布版本不因导入覆盖").isEqualTo(versionsBefore);
        assertThat(ruleReleaseCount()).as("规则发布快照不因导入覆盖").isEqualTo(releasesBefore);
    }

    // ===== 篡改哈希拒绝（即使对象已存在，哈希校验先于存在性） =====

    @Test
    void 配置包篡改哈希拒绝() throws Exception {
        // 接口模板内容被篡改（改动接口名）→ contentHash 与内容复算不一致 → 422
        String tampered = packageJson().replace("\"name\": \"付款单接入接口\"", "\"name\": \"被篡改的接口名\"");
        assertThat(tampered).as("替换生效").contains("被篡改的接口名");
        mvc.perform(post("/api/v1/ingestion/config-packages/import")
                        .with(user("admin")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tampered))
                .andExpect(status().isUnprocessableEntity());

        // 数据规则内容被篡改（改动常数方向值）→ 422
        String tamperedRule = packageJson().replace("\"constantValue\": \"PAY\"", "\"constantValue\": \"RECV\"");
        assertThat(tamperedRule).as("替换生效").contains("RECV");
        mvc.perform(post("/api/v1/ingestion/config-packages/import")
                        .with(user("admin")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tamperedRule))
                .andExpect(status().isUnprocessableEntity());
    }

    // ===== 导入后 HMAC 推送全链路 E2E（正常/异常/历史样本） =====

    @Test
    void 全链路E2E_正常异常历史样本推送_三表与目标断言() throws Exception {
        // 正常样本：bizNo 随机化（业务键隔离，跨运行幂等）→ 202 SYNCED
        String normal = sampleWithRandomBiz("samples/pay-order-normal.json");
        String normalResp = mvc.perform(signedPost(normal, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andReturn().getResponse().getContentAsString();
        Long normalBatch = extractBatchId(normalResp);
        // 三表 + 目标：ingest_request/interface_header/interface_line + target_record + tgt_pay_order
        Map<String, Object> request = jdbcTemplate.queryForMap(
                "SELECT status, interface_code FROM ingest_request WHERE id = ?", normalBatch);
        assertThat(request.get("status")).isEqualTo("SYNCED");
        assertThat(request.get("interface_code")).isEqualTo(PACKAGE_CODE);
        Integer headerCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_header WHERE request_id = ?", Integer.class, normalBatch);
        assertThat(headerCount).isEqualTo(1);
        Integer lineCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_line l JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ?", Integer.class, normalBatch);
        assertThat(lineCount).isEqualTo(2);
        String normalBizNo = (String) jdbcTemplate.queryForObject(
                "SELECT l.line_values->>'bizNo' FROM interface_line l "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ? AND l.line_no = 1",
                String.class, normalBatch);
        Map<String, Object> target = jdbcTemplate.queryForMap(
                "SELECT * FROM target_record WHERE source_record_key = ?", normalBizNo + "|2026-11-01");
        assertThat(target.get("target_type")).isEqualTo("PAY_ORDER");
        assertThat(target.get("accounting_status")).isEqualTo("NEW");
        Map<String, Object> payOrder = jdbcTemplate.queryForMap(
                "SELECT * FROM tgt_pay_order WHERE target_id = ?", target.get("id"));
        assertThat(payOrder.get("amount")).isEqualTo(new BigDecimal("1000.00"));
        assertThat(payOrder.get("direction")).isEqualTo("PAY");
        assertThat(payOrder.get("currency")).isEqualTo("CNY");

        // 异常样本：行级隔离 422 + 请求 REJECTED 留痕 + 错误定位到记录与字段
        String invalid = sampleWithRandomBiz("samples/pay-order-invalid.json");
        String invalidResp = mvc.perform(signedPost(invalid, "it-" + UUID.randomUUID()))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString();
        assertThat(invalidResp).as("错误定位到记录与字段").contains("records[0]").contains("records[2]");
        Long invalidBatch = extractBatchId(invalidResp);
        String details = jdbcTemplate.queryForObject(
                "SELECT l.error_details::text FROM interface_line l "
                        + "JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ? AND l.line_no = 1",
                String.class, invalidBatch);
        assertThat(details).contains("records[0].amount");
        Integer invalidTarget = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record tr JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?",
                Integer.class, invalidBatch);
        assertThat(invalidTarget).as("无效行不写目标").isZero();

        // 历史日期样本：交易日期 2026-01-15 保留（不被推送当日覆盖），归期按规则常量 2026-01-31
        String historical = sampleWithRandomBiz("samples/pay-order-historical.json");
        mvc.perform(signedPost(historical, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"));
        String histBizNo = extractJsonField(historical, "bizNo");
        Map<String, Object> histTarget = jdbcTemplate.queryForMap(
                "SELECT tr.accounting_date, po.trans_date FROM target_record tr "
                        + "JOIN tgt_pay_order po ON po.target_id = tr.id WHERE tr.source_record_key = ?",
                histBizNo + "|2026-01-15");
        assertThat(String.valueOf(histTarget.get("trans_date"))).as("历史交易日期保留").contains("2026-01-15");
        assertThat(String.valueOf(histTarget.get("accounting_date"))).as("归期按规则常量（非推送当日）")
                .contains("2026-01-31");

        // 重复推送正常样本（同业务键同报文、新幂等键）→ 业务键 DUPLICATE 不重复写目标
        mvc.perform(signedPost(normal, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.records[0].status").value("DUPLICATE"));
        Integer dupCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE source_record_key = ?", Integer.class,
                normalBizNo + "|2026-11-01");
        assertThat(dupCount).isEqualTo(1);
    }

    // ===== 辅助 =====

    /** 配置包完整导入请求体 = interfaceTemplate + dataRule 两文件合并。 */
    private String packageJson() throws Exception {
        Path dir = packageDir();
        String iface = Files.readString(dir.resolve("interface.json"), StandardCharsets.UTF_8).trim();
        String rule = Files.readString(dir.resolve("data-rule.json"), StandardCharsets.UTF_8).trim();
        return "{\"interfaceTemplate\":" + iface + ",\"dataRule\":" + rule + "}";
    }

    /** 样本推送前业务键随机化（bizNo 加随机后缀，跨运行幂等；日期/金额保持演示语义）。 */
    private String sampleWithRandomBiz(String relative) throws Exception {
        String body = Files.readString(packageDir().resolve(relative), StandardCharsets.UTF_8);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return body.replaceAll("(PAY-DEMO-[A-Z0-9-]*)", "$1" + suffix);
    }

    private void importPackage(String body) throws Exception {
        mvc.perform(post("/api/v1/ingestion/config-packages/import")
                        .with(user("admin")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andDo(org.springframework.test.web.servlet.result.MockMvcResultHandlers.print())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objects[0].status")
                        .value(org.hamcrest.Matchers.anyOf(
                                org.hamcrest.Matchers.is("IMPORTED"), org.hamcrest.Matchers.is("SKIPPED"))))
                .andExpect(jsonPath("$.objects[1].status")
                        .value(org.hamcrest.Matchers.anyOf(
                                org.hamcrest.Matchers.is("IMPORTED"), org.hamcrest.Matchers.is("SKIPPED"))));
    }

    private boolean requestStatusAny() {
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_def WHERE code = ? AND status = 'FROZEN'", Integer.class,
                PACKAGE_CODE);
        return rows != null && rows > 0;
    }

    private long interfaceVersionCount() {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_version v JOIN interface_def d ON d.id = v.interface_id "
                        + "WHERE d.code = ?", Long.class, PACKAGE_CODE);
        return count == null ? 0 : count;
    }

    private long ruleReleaseCount() {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rule_release r JOIN data_rule d ON d.id = r.config_id "
                        + "WHERE r.config_type = 'data_rule' AND d.code = ?", Long.class, RULE_CODE);
        return count == null ? 0 : count;
    }

    private Long extractBatchId(String responseJson) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\"batchId\"\\s*:\\s*(\\d+)").matcher(responseJson);
        if (!matcher.find()) {
            throw new IllegalStateException("响应无 batchId：" + responseJson);
        }
        return Long.parseLong(matcher.group(1));
    }

    private String extractJsonField(String body, String field) {
        int idx = body.indexOf("\"" + field + "\":");
        int start = body.indexOf('"', body.indexOf(':', idx) + 1) + 1;
        int end = body.indexOf('"', start);
        return body.substring(start, end);
    }

    private MockHttpServletRequestBuilder signedPost(String body, String idempotencyKey) {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST",
                "/api/v1/ingestion/" + PACKAGE_CODE + "/records", HmacSignatureService.sha256Hex(body.getBytes()));
        return post("/api/v1/ingestion/" + PACKAGE_CODE + "/records")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Client-Id", CLIENT_ID)
                .header("X-Timestamp", ts)
                .header("X-Nonce", nonce)
                .header("X-Signature", sig)
                .header("Idempotency-Key", idempotencyKey)
                .content(body);
    }
}
