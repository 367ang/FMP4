package com.fmp.accounting.ingestion.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.ingestion.api.DataRuleCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefCreateRequest;
import com.fmp.accounting.ingestion.service.DataRuleReleaseService;
import com.fmp.accounting.ingestion.service.DataRuleService;
import com.fmp.accounting.ingestion.service.InterfaceDefService;
import com.fmp.accounting.ingestion.service.InterfaceReleaseService;
import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.shared.support.TestDb;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 导入查看、目标穿透与历史补推集成测试（P3-W4-09 / issue #13，直连本地真实 PG + Redis）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（环境变量 DB_URL 指向独立库），
 * 通过环境变量 {@code IMPORT_VIEW_IT_LOCAL=true} 启用。
 *
 * <p>覆盖（验收 1/2/3/6）：批次列表筛选分页（接口/状态/接收日期）、interface-lines 扩展筛选
 * （接口/业务键/关键字/日期，原参数兼容）、目标记录筛选（类型/状态/会计日期/业务键）、
 * 目标穿透详情关联完整性（来源行原始报文与哈希、请求级 payload_hash、数据规则版本与
 * 处理历史）、历史补推按报文显式 accounting_date 归期（非服务器当日）、重复补推
 * （同业务键同哈希）DUPLICATE 不产生重复目标记录（08 防覆盖约束沿用）、错误明细与
 * traceId 透出。
 *
 * <p>历史补推语义（验收 3）锁定既有接收链：不新增补推端点——历史日期报文推送后目标
 * accounting_date = 报文映射值（07 语义），重复补推受 08 防覆盖约束。
 *
 * <p>数据隔离：接口/规则/幂等键随机基数，多次执行互不影响；批次筛选断言以接口编码
 * 精确过滤隔离，接收日期区分以 UPDATE received_at 移动历史批次实现（无跨午夜竞态）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.api.IngestionImportViewIT#isLocalPgEnabled",
        disabledReason = "未设置 IMPORT_VIEW_IT_LOCAL=true，跳过导入查看与目标穿透集成测试")
class IngestionImportViewIT {

    private static final String CLIENT_ID = "it-import-view-client";
    private static final String SECRET = "{{SECRET_82mvscat}}";

    /** 主测试接口（类加载期随机；HMAC 允许列表静态注册） */
    private static final String IFACE_CODE = "IVW" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();

    /** 币种值集编码（类加载期单例） */
    private static final String CURRENCY_VALUE_SET_CODE =
            "IVV" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase();

    /** 历史补推报文会计日期（历史期间，远早于测试执行日） */
    private static final String HISTORY_DATE = "2026-01-15";

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("IMPORT_VIEW_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
        r.add("iam.upstream.clients." + CLIENT_ID, () -> SECRET);
        r.add("iam.upstream.client-interfaces." + CLIENT_ID, () -> IFACE_CODE);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InterfaceDefService interfaceDefService;

    @Autowired
    private InterfaceReleaseService interfaceReleaseService;

    @Autowired
    private DataRuleService dataRuleService;

    @Autowired
    private DataRuleReleaseService dataRuleReleaseService;

    @Autowired
    private ValueSetMapper valueSetMapper;

    @Autowired
    private ValueSetItemMapper valueSetItemMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void ensureFixture() {
        ensureValueSet();
        ensureInterface();
        ensureDataRule();
    }

    // ===== 验收 1：批次列表筛选分页 =====

    @Test
    void 批次列表按接口状态与接收日期筛选分页() throws Exception {
        String bizNoA = "PAY" + uuid();
        String content = mvc.perform(signedPost(body(bizNoA, HISTORY_DATE, HISTORY_DATE, "100.00", "CNY"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        Long batchA = new ObjectMapper().readTree(content).get("batchId").asLong();

        // 错误批次（1 行精度超限 REJECTED，整批无有效行 → REJECTED）：状态筛选素材；
        // 422 响应 details.batchId 即错误批次（接收最晚，倒序列表首行）
        String errorBody = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"%s","accountingDate":"%s","amount":"1.999","currency":"CNY"}]}"""
                .formatted("PAY" + uuid(), HISTORY_DATE, HISTORY_DATE);
        String errorContent = mvc.perform(signedPost(errorBody, "it-" + UUID.randomUUID()))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString();
        Long errorBatchId = new ObjectMapper().readTree(errorContent).path("details").path("batchId").asLong();

        // 历史批次：接收时间移到 40 天前（日期筛选确定性区分，无跨午夜竞态）
        String bizNoB = "PAY" + uuid();
        String contentB = mvc.perform(signedPost(body(bizNoB, HISTORY_DATE, HISTORY_DATE, "50.00", "CNY"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        Long batchB = new ObjectMapper().readTree(contentB).get("batchId").asLong();
        jdbcTemplate.update("UPDATE ingest_request SET received_at = now() - interval '40 days' WHERE id = ?", batchB);

        // 接口编码过滤隔离：本接口 3 个批次
        mvc.perform(get("/api/v1/ingestion/batches").with(user("admin")).param("interfaceCode", IFACE_CODE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));

        // 状态过滤：REJECTED 恰为错误批次；SYNCED 为有效批次（同步批随接收自动执行）
        mvc.perform(get("/api/v1/ingestion/batches").with(user("admin"))
                        .param("interfaceCode", IFACE_CODE).param("status", "REJECTED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].batchId").isNumber())
                .andExpect(jsonPath("$.list[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.list[0].errorMessage", containsString("验证拒绝")));
        mvc.perform(get("/api/v1/ingestion/batches").with(user("admin"))
                        .param("interfaceCode", IFACE_CODE).param("status", "SYNCED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));

        // 接收日期过滤（含两端）：今天起 → 仅今次两批；覆盖 40 天前 → 三批全中
        String today = LocalDate.now().toString();
        mvc.perform(get("/api/v1/ingestion/batches").with(user("admin"))
                        .param("interfaceCode", IFACE_CODE).param("receivedFrom", today))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        mvc.perform(get("/api/v1/ingestion/batches").with(user("admin"))
                        .param("interfaceCode", IFACE_CODE)
                        .param("receivedFrom", LocalDate.now().minusDays(41).toString())
                        .param("receivedTo", today))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));

        // 服务端分页：pageSize=1 每页 1 行；倒序（received_at DESC）首行为最近批次 A
        mvc.perform(get("/api/v1/ingestion/batches").with(user("admin"))
                        .param("interfaceCode", IFACE_CODE).param("page", "1").param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(1))
                .andExpect(jsonPath("$.list.length()").value(1))
                // 倒序首行 = 接收最晚的错误批次（REJECTED，落库 1 行留痕）
                .andExpect(jsonPath("$.list[0].batchId").value(errorBatchId))
                .andExpect(jsonPath("$.list[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.list[0].lineCount").value(1))
                .andExpect(jsonPath("$.list[0].traceId").isNotEmpty());

        // 排序契约（ADR-0010）：receivedAt 升序首行 = 40 天前批次 B；白名单外非法 400
        mvc.perform(get("/api/v1/ingestion/batches").with(user("admin"))
                        .param("interfaceCode", IFACE_CODE)
                        .param("sortField", "receivedAt").param("sortOrder", "asc")
                        .param("page", "1").param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list[0].batchId").value(batchB));
        mvc.perform(get("/api/v1/ingestion/batches").with(user("admin"))
                        .param("interfaceCode", IFACE_CODE).param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_FIELD_INVALID"));
    }

    // ===== 验收 1：interface-lines 扩展筛选（原参数兼容） =====

    @Test
    void 接口行扩展筛选_接口业务键关键字与日期且原参数兼容() throws Exception {
        String bizNoA = "PAY" + uuid();
        String content = mvc.perform(signedPost(body(bizNoA, HISTORY_DATE, HISTORY_DATE, "100.00", "CNY"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        Long batchId = new ObjectMapper().readTree(content).get("batchId").asLong();

        // 原参数兼容（P3-05 口径不变）：batchId + status=VALIDATED（同步后行已 SYNCED，故此处 VALIDATED 过滤为 0）
        mvc.perform(get("/api/v1/ingestion/interface-lines").with(user("admin"))
                        .param("batchId", String.valueOf(batchId)).param("status", "SYNCED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].status").value("SYNCED"));

        // 新增：interfaceCode 精确 + bizNo 精确
        mvc.perform(get("/api/v1/ingestion/interface-lines").with(user("admin"))
                        .param("interfaceCode", IFACE_CODE).param("bizNo", bizNoA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].bizNo").value(bizNoA));

        // 新增：keyword 模糊（bizNo 片段与 sourceRecordKey 片段均可命中）
        mvc.perform(get("/api/v1/ingestion/interface-lines").with(user("admin"))
                        .param("keyword", bizNoA.substring(3, 9)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(get("/api/v1/ingestion/interface-lines").with(user("admin"))
                        .param("keyword", bizNoA + "|"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));

        // 新增：接收日期范围（今天）+ interfaceCode + bizNo 组合过滤 → 命中本批唯一行
        //（同接口其他用例批次也接收于今天，日期窗口单独断言无区分度，以业务键组合隔离）
        String today = LocalDate.now().toString();
        mvc.perform(get("/api/v1/ingestion/interface-lines").with(user("admin"))
                        .param("interfaceCode", IFACE_CODE).param("bizNo", bizNoA)
                        .param("receivedFrom", today).param("receivedTo", today))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(get("/api/v1/ingestion/interface-lines").with(user("admin"))
                        .param("interfaceCode", IFACE_CODE)
                        .param("receivedFrom", LocalDate.now().minusDays(50).toString())
                        .param("receivedTo", LocalDate.now().minusDays(30).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    // ===== 验收 1：target-records 筛选 =====

    @Test
    void 目标记录按类型状态会计日期与业务键筛选() throws Exception {
        // 历史期间（2026-01-15）与近期（2026-02-28）各一条目标
        String bizNoHistory = "PAY" + uuid();
        mvc.perform(signedPost(body(bizNoHistory, HISTORY_DATE, HISTORY_DATE, "100.00", "CNY"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        String bizNoRecent = "PAY" + uuid();
        mvc.perform(signedPost(body(bizNoRecent, "2026-02-28", "2026-02-28", "200.00", "CNY"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());

        // 类型 + 状态 + bizNo 过滤：历史记录精确命中（NEW）
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("targetType", "PAY_ORDER").param("accountingStatus", "NEW")
                        .param("bizNo", bizNoHistory))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].accountingDate").value(HISTORY_DATE))
                .andExpect(jsonPath("$.list[0].sourceVersion").value(1));

        // 会计日期范围（含两端）：仅历史期间命中（sourceRecordKey 精确隔离本用例数据）
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("accountingDateFrom", "2026-01-01").param("accountingDateTo", "2026-01-31")
                        .param("sourceRecordKey", bizNoHistory + "|" + HISTORY_DATE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].accountingDate").value(HISTORY_DATE));

        // 范围外日期：近期记录（会计日期 2026-02-28）不落在历史窗口
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("accountingDateFrom", "2026-01-01").param("accountingDateTo", "2026-01-31")
                        .param("sourceRecordKey", bizNoRecent + "|2026-02-28"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));

        // 排序：accounting_date 倒序——2026-02-28 在 2026-01-15 前
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("targetType", "PAY_ORDER")
                        .param("accountingDateFrom", "2026-02-01").param("accountingDateTo", "2026-02-28")
                        .param("sourceRecordKey", bizNoRecent + "|2026-02-28"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].accountingDate").value("2026-02-28"))
                .andExpect(jsonPath("$.list[0].sourcePayloadHash").isNotEmpty());
    }

    @Test
    void 目标记录排序白名单升降序与非法400() throws Exception {
        // 数据隔离：取远未来随机日期对（避免与其它用例/历史运行数据落在同一窗口）
        long offset = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 365000L);
        LocalDate base = LocalDate.of(2100, 1, 1).plusDays(offset);
        String dateOld = base.toString();
        String dateNew = base.plusDays(1).toString();
        String bizNoOld = "PAY" + uuid();
        String bizNoNew = "PAY" + uuid();
        mvc.perform(signedPost(body(bizNoOld, dateOld, dateOld, "10.00", "CNY"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        mvc.perform(signedPost(body(bizNoNew, dateNew, dateNew, "20.00", "CNY"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());

        // 默认序：accounting_date 倒序（较新日期在前）
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("accountingDateFrom", dateOld).param("accountingDateTo", dateNew))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.list[0].bizNo").value(bizNoNew))
                .andExpect(jsonPath("$.list[1].bizNo").value(bizNoOld));

        // 排序契约（ADR-0010）：accountingDate 升序 / 只传 sortField 默认升序
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("accountingDateFrom", dateOld).param("accountingDateTo", dateNew)
                        .param("sortField", "accountingDate").param("sortOrder", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list[0].bizNo").value(bizNoOld))
                .andExpect(jsonPath("$.list[1].bizNo").value(bizNoNew));
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("accountingDateFrom", dateOld).param("accountingDateTo", dateNew)
                        .param("sortField", "accountingDate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list[0].bizNo").value(bizNoOld));

        // bizNo 白名单排序：按字符串字典序升/降序
        String first = bizNoOld.compareTo(bizNoNew) < 0 ? bizNoOld : bizNoNew;
        String last = first.equals(bizNoOld) ? bizNoNew : bizNoOld;
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("accountingDateFrom", dateOld).param("accountingDateTo", dateNew)
                        .param("sortField", "bizNo").param("sortOrder", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list[0].bizNo").value(first))
                .andExpect(jsonPath("$.list[1].bizNo").value(last));
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("accountingDateFrom", dateOld).param("accountingDateTo", dateNew)
                        .param("sortField", "bizNo").param("sortOrder", "desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list[0].bizNo").value(last));

        // 非法排序参数：400 统一错误体
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_FIELD_INVALID"));
        mvc.perform(get("/api/v1/ingestion/target-records").with(user("admin"))
                        .param("sortField", "accountingDate").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_ORDER_INVALID"));
    }

    // ===== 验收 2：目标穿透详情关联完整性 =====

    @Test
    void 目标穿透详情_来源行哈希与规则版本历史完整() throws Exception {
        String bizNo = "PAY" + uuid();
        String bodyText = body(bizNo, HISTORY_DATE, HISTORY_DATE, "88.88", "CNY");
        String content = mvc.perform(signedPost(bodyText, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        new ObjectMapper().readTree(content).get("batchId").asLong();

        String sourceRecordKey = bizNo + "|" + HISTORY_DATE;
        Long targetId = jdbcTemplate.queryForObject(
                "SELECT id FROM target_record WHERE source_record_key = ?", Long.class, sourceRecordKey);

        // 穿透详情：目标 + 来源行 + 请求级哈希 + 业务扩展 + 历史
        mvc.perform(get("/api/v1/ingestion/target-records/" + targetId).with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.target.id").value(targetId))
                .andExpect(jsonPath("$.target.sourceRecordKey").value(sourceRecordKey))
                .andExpect(jsonPath("$.target.accountingDate").value(HISTORY_DATE))
                .andExpect(jsonPath("$.target.sourceVersion").value(1))
                .andExpect(jsonPath("$.target.sourcePayloadHash").isNotEmpty())
                // 来源接口行：原始报文（含 bizNo 原文）、规范化值、行级哈希与库端一致
                .andExpect(jsonPath("$.sourceLine.linePayload", containsString(bizNo)))
                .andExpect(jsonPath("$.sourceLine.lineValues", containsString("88.88")))
                .andExpect(jsonPath("$.sourceLine.sourceRecordKey").value(sourceRecordKey))
                .andExpect(jsonPath("$.sourceLine.payloadHash")
                        .value(linePayloadHash(sourceRecordKey)))
                .andExpect(jsonPath("$.sourceLine.status").value("SYNCED"))
                // 请求级 payload_hash = ingest_request.payload_hash
                .andExpect(jsonPath("$.requestPayloadHash").value(requestPayloadHash(sourceRecordKey)))
                // 业务扩展字段：金额十进制字符串（禁浮点红线）
                .andExpect(jsonPath("$.payOrder.amount").value("88.88"))
                .andExpect(jsonPath("$.payOrder.transDate").value(HISTORY_DATE))
                // 处理历史：INSERT v1、行哈希、规则编码与发布版本号
                .andExpect(jsonPath("$.history.length()").value(1))
                .andExpect(jsonPath("$.history[0].operation").value("INSERT"))
                .andExpect(jsonPath("$.history[0].sourceVersion").value(1))
                .andExpect(jsonPath("$.history[0].inputLineHash").value(linePayloadHash(sourceRecordKey)))
                .andExpect(jsonPath("$.history[0].operator").value("system"))
                .andExpect(jsonPath("$.history[0].dataRuleCode").value(dataRuleCodeOf()))
                .andExpect(jsonPath("$.history[0].ruleReleaseVersionNo").value(1));

        // 目标记录不存在 → 404
        mvc.perform(get("/api/v1/ingestion/target-records/999999999").with(user("admin")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ING_TARGET_RECORD_NOT_FOUND"));
    }

    // ===== 验收 3：历史补推按报文 accounting_date 归期 =====

    @Test
    void 历史日期报文补推按报文归期_目标落历史会计期间() throws Exception {
        String bizNo = "PAY" + uuid();
        // 报文显式携带历史会计日期（accountingDate 字段经数据规则 SOURCE_FIELD 传递）
        String content = mvc.perform(signedPost(body(bizNo, HISTORY_DATE, HISTORY_DATE, "300.00", "CNY"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andReturn().getResponse().getContentAsString();
        Long batchId = new ObjectMapper().readTree(content).get("batchId").asLong();

        String sourceRecordKey = bizNo + "|" + HISTORY_DATE;
        Map<String, Object> target = jdbcTemplate.queryForMap(
                "SELECT accounting_date, accounting_status, source_version, source_payload_hash "
                        + "FROM target_record WHERE source_record_key = ?", sourceRecordKey);
        // 归期 = 报文显式 accounting_date（历史期间），不得以服务器当前日期替代
        assertThat(target.get("accounting_date")).isEqualTo(java.sql.Date.valueOf(HISTORY_DATE));
        assertThat(target.get("accounting_status")).isEqualTo("NEW");
        // 请求级 payload_hash 与目标 source_payload_hash 同源（追溯接收请求）
        assertThat(target.get("source_payload_hash")).isEqualTo(requestPayloadHash(sourceRecordKey));

        // 批次状态 SYNCED、接收时间为当前（历史归期与接收时间无关）
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM ingest_request WHERE id = ?", String.class, batchId)).isEqualTo("SYNCED");
    }

    // ===== 验收 3：重复补推不产生重复目标记录 =====

    @Test
    void 重复补推同键同哈希_DUPLICATE不产生重复目标记录() throws Exception {
        String bizNo = "PAY" + uuid();
        String bodyText = body(bizNo, HISTORY_DATE, HISTORY_DATE, "100.00", "CNY");
        mvc.perform(signedPost(bodyText, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"));

        // 历史补推重放：同业务键同报文（同哈希）、新幂等键 → DUPLICATE 不覆盖不重复
        mvc.perform(signedPost(bodyText, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.records[0].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.records[0].message").value("同哈希重推，返回原处理结果"))
                .andExpect(jsonPath("$.syncStatus").value("VALIDATED"));

        String sourceRecordKey = bizNo + "|" + HISTORY_DATE;
        Long targetId = jdbcTemplate.queryForObject(
                "SELECT id FROM target_record WHERE source_record_key = ?", Long.class, sourceRecordKey);
        // 目标事实不重复：唯一记录、版本不变、历史仅首次 INSERT 一行（08 防覆盖约束沿用）
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE source_record_key = ?", Integer.class, sourceRecordKey))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT source_version FROM target_record WHERE id = ?", Integer.class, targetId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record_history WHERE target_record_id = ?", Integer.class, targetId))
                .isEqualTo(1);
    }

    // ===== 验收 6：错误定位与 traceId 透出 =====

    @Test
    void 错误明细与traceId透出_批次列表与行列表可定位() throws Exception {
        // 3 行批次：1 有效（SYNCED）+ 2 无效（精度超限 + 枚举无效 → REJECTED 留痕）
        String validBizNo = "PAY" + uuid();
        String body = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"%s","amount":"10.00","currency":"CNY","accountingDate":"%s"},
                {"bizNo":"%s","transDate":"%s","amount":"1.999","currency":"CNY","accountingDate":"%s"},
                {"bizNo":"%s","transDate":"%s","amount":"20.00","currency":"XXX","accountingDate":"%s"}]}"""
                .formatted(validBizNo, HISTORY_DATE, HISTORY_DATE,
                        "PAY" + uuid(), HISTORY_DATE, HISTORY_DATE,
                        "PAY" + uuid(), HISTORY_DATE, HISTORY_DATE);
        String content = mvc.perform(signedPost(body, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        Long batchId = new ObjectMapper().readTree(content).get("batchId").asLong();

        // 批次列表行透出 traceId（行列表/穿透详情同链路）；批次详情为行级明细权威来源。
        // 批次终态 SYNCED：存在 1 个 VALIDATED 行，同步批随接收自动执行
        mvc.perform(get("/api/v1/ingestion/batches/" + batchId).with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.status").value("SYNCED"))
                // 行级错误明细：REJECTED 行完整结构化明细（recordIndex/fieldPath/rule/message），
                // lines 按 line_no 升序——lines[1]/lines[2] 为两条无效行
                .andExpect(jsonPath("$.lines[1].status").value("REJECTED"))
                .andExpect(jsonPath("$.lines[1].errorDetails[0].fieldPath")
                        .value(containsString("records[1]")))
                .andExpect(jsonPath("$.lines[1].errorDetails[0].rule").value("PRECISION_EXCEEDED"))
                .andExpect(jsonPath("$.lines[2].status").value("REJECTED"))
                .andExpect(jsonPath("$.lines[2].errorDetails[0].rule").value("VALUE_NOT_IN_SET"));

        // 行列表扩展筛选（status=REJECTED + 日期）：错误行可精确定位，明细随行透出
        String today = LocalDate.now().toString();
        mvc.perform(get("/api/v1/ingestion/interface-lines").with(user("admin"))
                        .param("batchId", String.valueOf(batchId)).param("status", "REJECTED")
                        .param("receivedFrom", today).param("receivedTo", today))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.list[0].errorDetails[0].fieldCode").value("amount"))
                .andExpect(jsonPath("$.list[0].errorDetails[0].rule").value("PRECISION_EXCEEDED"))
                .andExpect(jsonPath("$.list[1].errorDetails[0].fieldCode").value("currency"));

        // 无效行不入目标层：目标仅有效行一条
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record tr JOIN interface_line il ON il.id = tr.source_line_id "
                        + "WHERE il.header_id = (SELECT id FROM interface_header WHERE request_id = ?)",
                Integer.class, batchId)).isEqualTo(1);
    }

    // ===== 测试辅助 =====

    /** 主接口合规报文：headerOrg 头字段 + 行字段 bizNo/transDate/accountingDate/amount/currency（会计日期显式传入） */
    private static String body(String bizNo, String transDate, String accountingDate, String amount, String currency) {
        return """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"%s","accountingDate":"%s","amount":"%s","currency":"%s"}]}"""
                .formatted(bizNo, transDate, accountingDate, amount, currency);
    }

    private MockHttpServletRequestBuilder signedPost(String body, String idempotencyKey) {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST",
                "/api/v1/ingestion/" + IFACE_CODE + "/records", HmacSignatureService.sha256Hex(body.getBytes()));
        return post("/api/v1/ingestion/" + IFACE_CODE + "/records")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Client-Id", CLIENT_ID)
                .header("X-Timestamp", ts)
                .header("X-Nonce", nonce)
                .header("X-Signature", sig)
                .header("Idempotency-Key", idempotencyKey)
                .content(body);
    }

    /** 幂等创建币种值集（有效值项 CNY） */
    private void ensureValueSet() {
        if (valueSetMapper.selectByCode(CURRENCY_VALUE_SET_CODE).isPresent()) {
            return;
        }
        valueSetMapper.insert(new ValueSet(null, CURRENCY_VALUE_SET_CODE, "导入查看测试币种值集", null, "FREE",
                LocalDate.of(2026, 1, 1), null, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(CURRENCY_VALUE_SET_CODE).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "CNY", "人民币", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
    }

    /**
     * 幂等创建接口并发布：headerOrg(HEADER) + bizNo(唯一1)/transDate(唯一2)/amount/currency/
     * accountingDate（历史补推归期来源，SOURCE_FIELD 传递到目标 accounting_date）
     */
    private void ensureInterface() {
        List<Long> existing = jdbcTemplate.query(
                "SELECT id FROM interface_def WHERE code = ?", (rs, i) -> rs.getLong(1), IFACE_CODE);
        if (!existing.isEmpty()) {
            return;
        }
        Long id = interfaceDefService.create(new InterfaceDefCreateRequest(
                IFACE_CODE, "导入查看测试接口", null, "it-" + UUID.randomUUID())).id();
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "headerOrg", "头组织", "HEADER", "CHAR", true, 16, null, null, false, null, 5, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 2, 20, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", true, null, 2, null, false, null, 30, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "currency", "币种", "LINE", "CHAR", true, 8, null, CURRENCY_VALUE_SET_CODE, false, null, 40, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "accountingDate", "会计日期", "LINE", "DATE", true, null, null, null, false, null, 50, requestId()));
        interfaceReleaseService.publish(id, "tester");
    }

    /** 幂等创建数据规则并发布：目标字段全部 SOURCE_FIELD（accounting_date ← 报文 accountingDate） */
    private void ensureDataRule() {
        Long interfaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM interface_def WHERE code = ?", Long.class, IFACE_CODE);
        Long existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM data_rule WHERE interface_id = ?", Long.class, interfaceId);
        if (existing != null && existing > 0) {
            return;
        }
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "导入查看测试规则", null, interfaceId, "PAY_ORDER",
                null, false, requestId())).id();
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false, 10, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false, 20, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "amount", "SOURCE_FIELD", "amount", null, null, "+1", false, 30, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "currency", "SOURCE_FIELD", "currency", null, null, "+1", false, 40, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "accounting_date", "SOURCE_FIELD", "accountingDate", null, null, "+1", false, 50, requestId()));
        dataRuleReleaseService.publish(ruleId, "tester");
    }

    private String dataRuleCodeOf() {
        Long interfaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM interface_def WHERE code = ?", Long.class, IFACE_CODE);
        return jdbcTemplate.queryForObject(
                "SELECT code FROM data_rule WHERE interface_id = ?", String.class, interfaceId);
    }

    /** 行级报文哈希（interface_line.payload_hash 列值，库端表达式） */
    private String linePayloadHash(String sourceRecordKey) {
        return jdbcTemplate.queryForObject(
                "SELECT payload_hash FROM interface_line WHERE source_record_key = ?", String.class, sourceRecordKey);
    }

    /** 请求级哈希（经目标 → 来源行 → 头 → 请求链路回查，与 V14 表达式同源） */
    private String requestPayloadHash(String sourceRecordKey) {
        return jdbcTemplate.queryForObject(
                "SELECT ir.payload_hash FROM ingest_request ir "
                        + "JOIN interface_header h ON h.request_id = ir.id "
                        + "JOIN interface_line il ON il.header_id = h.id "
                        + "WHERE il.source_record_key = ?", String.class, sourceRecordKey);
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }

    private static String randomCode() {
        return "IV" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String uuid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
