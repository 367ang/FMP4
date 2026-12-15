package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.ingestion.api.IngestBatchSummaryResponse;
import com.fmp.accounting.ingestion.service.IngestionQueryService;
import com.fmp.accounting.ingestion.service.TargetCorrectionService;
import com.fmp.accounting.ingestion.service.TargetSyncService;
import com.fmp.accounting.ingestion.service.UpstreamRecordService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 上游通用接入端点契约测试（P3-08）：Idempotency-Key 必填、202 状态摘要、
 * 422 完整错误明细、409 幂等冲突、批次查询与统一错误体。
 */
@WebMvcTest(controllers = UpstreamRecordController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class UpstreamRecordControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UpstreamRecordService upstreamRecordService;

    @MockitoBean
    private TargetSyncService targetSyncService;

    @MockitoBean
    private TargetCorrectionService targetCorrectionService;

    @MockitoBean
    private IngestionQueryService ingestionQueryService;

    @Test
    void 缺少幂等键返回400统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/ingestion/PAY_ORDER/records")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_IDEMPOTENCY_KEY_REQUIRED"));
    }

    @Test
    void 接收成功返回202与状态摘要_同步结果随响应透出() throws Exception {
        when(upstreamRecordService.receive(eq("PAY_ORDER"), eq("idem-1"), any()))
                .thenReturn(new UpstreamRecordService.ReceiveOutcome(false, 100L,
                        "PAY_ORDER", "PAYMENT", "VALIDATED", 2,
                        List.of(new UpstreamRecordService.LineResult(1, "PAY001", "PAY001|2026-11-01",
                                "VALIDATED", null, null),
                                new UpstreamRecordService.LineResult(2, "PAY002", "PAY002|2026-11-01",
                                        "DUPLICATE", "业务唯一键已存在，本行未重复入库",
                                        List.of(UpstreamRecordService.errorDetail(2, "records[1]",
                                                "", "DUPLICATE_KEY_EXISTS", "业务唯一键已存在")))),
                        "重复未入库 1 行（请求内 0、业务键已存在 1）", null));
        when(targetSyncService.syncBatch(100L))
                .thenReturn(new TargetSyncService.SyncOutcome("SYNCED", "同步完成 1 行"));

        mockMvc.perform(post("/api/v1/ingestion/PAY_ORDER/records")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-1")
                        .content("{\"sourceSystem\":\"PAYMENT\",\"records\":[]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.batchId").value(100))
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.recordCount").value(2))
                .andExpect(jsonPath("$.records[0].status").value("VALIDATED"))
                .andExpect(jsonPath("$.records[1].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.records[1].errorDetails[0].rule").value("DUPLICATE_KEY_EXISTS"))
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.syncMessage").value("同步完成 1 行"));
    }

    @Test
    void 校验失败返回422完整错误明细与批次号() throws Exception {
        when(upstreamRecordService.receive(anyString(), anyString(), any()))
                .thenReturn(new UpstreamRecordService.ReceiveOutcome(false, 101L,
                        "PAY_ORDER", "PAYMENT", "REJECTED", 0, null, null,
                        List.of(UpstreamRecordService.errorDetail(1, "records[0].amount", "amount",
                                "TYPE_INVALID", "DECIMAL 字段须为 JSON 字符串（十进制），禁止浮点数字面量：amount"))));

        mockMvc.perform(post("/api/v1/ingestion/PAY_ORDER/records")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-2")
                        .content("{\"sourceSystem\":\"PAYMENT\",\"records\":[]}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_RECORDS_INVALID"))
                .andExpect(jsonPath("$.details.errors[0].rule").value("TYPE_INVALID"))
                .andExpect(jsonPath("$.details.errors[0].fieldPath").value("records[0].amount"))
                .andExpect(jsonPath("$.details.batchId").value(101));
    }

    @Test
    void 同键不同报文返回409幂等冲突() throws Exception {
        when(upstreamRecordService.receive(anyString(), anyString(), any()))
                .thenThrow(BizException.conflict("ING_REQUEST_PAYLOAD_CONFLICT",
                        "同一幂等键已绑定不同报文，拒绝覆盖：batchId=100"));

        mockMvc.perform(post("/api/v1/ingestion/PAY_ORDER/records")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-3")
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ING_REQUEST_PAYLOAD_CONFLICT"));
    }

    @Test
    void 批次查询返回状态与行级明细() throws Exception {
        when(upstreamRecordService.batch(100L)).thenReturn(new IngestBatchResponse(
                100L, "PAY_ORDER", "PAYMENT", "VALIDATED", null, "trace-1", null, null,
                List.of(new IngestBatchResponse.LineStatus(1L, 1, "PAY001", "PAY001|2026-11-01",
                        "VALIDATED", null, null))));

        mockMvc.perform(get("/api/v1/ingestion/batches/100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchId").value(100))
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.traceId").value("trace-1"))
                .andExpect(jsonPath("$.lines[0].sourceRecordKey").value("PAY001|2026-11-01"));
    }

    @Test
    void 批次不存在返回404统一错误体() throws Exception {
        when(upstreamRecordService.batch(999L)).thenThrow(
                BizException.notFound("ING_BATCH_NOT_FOUND", "接收批次不存在：batchId=999"));

        mockMvc.perform(get("/api/v1/ingestion/batches/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ING_BATCH_NOT_FOUND"));
    }

    // ===== 导入查看查询端点契约（P3-W4-09 / issue #13） =====

    @Test
    void 批次列表返回分页概要与行数() throws Exception {
        when(ingestionQueryService.listBatches(eq("PAY_ORDER"), eq("SYNCED"), any(), any(), isNull(), isNull(), any()))
                .thenReturn(PageResponse.of(1, new PageRequest(),
                        List.of(new IngestBatchSummaryResponse(100L, "PAY_ORDER", "PAYMENT",
                                "SYNCED", null, "trace-1", null, 2))));

        mockMvc.perform(get("/api/v1/ingestion/batches")
                        .param("interfaceCode", "PAY_ORDER").param("status", "SYNCED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].batchId").value(100))
                .andExpect(jsonPath("$.list[0].lineCount").value(2))
                .andExpect(jsonPath("$.list[0].traceId").value("trace-1"));
    }

    @Test
    void 批次列表排序参数命中白名单透传service_非法返回400() throws Exception {
        when(ingestionQueryService.listBatches(isNull(), isNull(), isNull(), isNull(),
                eq("receivedAt"), eq("asc"), any()))
                .thenReturn(PageResponse.of(0, new PageRequest(), List.of()));

        mockMvc.perform(get("/api/v1/ingestion/batches")
                        .param("sortField", "receivedAt").param("sortOrder", "asc"))
                .andExpect(status().isOk());
        verify(ingestionQueryService).listBatches(isNull(), isNull(), isNull(), isNull(),
                eq("receivedAt"), eq("asc"), any());

        mockMvc.perform(get("/api/v1/ingestion/batches").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/ingestion/batches").param("sortOrder", "asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/ingestion/batches")
                        .param("sortField", "receivedAt").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_ORDER_INVALID"));
    }

    @Test
    void 目标记录列表排序参数命中白名单透传service_非法返回400() throws Exception {
        when(ingestionQueryService.listTargetRecords(isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("bizNo"), eq("desc"), any()))
                .thenReturn(PageResponse.of(0, new PageRequest(), List.of()));

        mockMvc.perform(get("/api/v1/ingestion/target-records")
                        .param("sortField", "bizNo").param("sortOrder", "desc"))
                .andExpect(status().isOk());
        verify(ingestionQueryService).listTargetRecords(isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("bizNo"), eq("desc"), any());

        mockMvc.perform(get("/api/v1/ingestion/target-records").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/ingestion/target-records").param("sortOrder", "asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_FIELD_INVALID"));
        mockMvc.perform(get("/api/v1/ingestion/target-records")
                        .param("sortField", "accountingDate").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_SORT_ORDER_INVALID"));
    }

    @Test
    void 目标记录排序白名单与OpenAPI枚举一致() throws Exception {
        // 契约兜底：@Schema(allowableValues) 枚举与运行时白名单（Controller 常量）一致
        var method = UpstreamRecordController.class.getMethod("listTargetRecords",
                String.class, String.class, LocalDate.class, LocalDate.class, String.class, String.class,
                String.class, String.class, PageRequest.class);
        var allowableValues = new ArrayList<List<String>>();
        for (var p : method.getParameters()) {
            var param = p.getAnnotation(io.swagger.v3.oas.annotations.Parameter.class);
            if (param != null && param.schema() != null
                    && param.schema().allowableValues() != null && param.schema().allowableValues().length > 0) {
                allowableValues.add(List.of(param.schema().allowableValues()));
            }
        }
        assertThat(allowableValues).contains(
                UpstreamRecordController.TARGET_RECORD_SORT_FIELDS,
                List.of("asc", "desc"));
    }

    @Test
    void 目标穿透详情返回完整链路_目标不存在返回404() throws Exception {
        when(ingestionQueryService.targetRecordDetail(999L)).thenThrow(
                BizException.notFound("ING_TARGET_RECORD_NOT_FOUND", "目标记录不存在：id=999"));

        mockMvc.perform(get("/api/v1/ingestion/target-records/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ING_TARGET_RECORD_NOT_FOUND"));
    }

    @Test
    void 批次列表与目标状态非法值返回400() throws Exception {
        mockMvc.perform(get("/api/v1/ingestion/batches").param("status", "BOGUS"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/ingestion/target-records").param("accountingStatus", "BOGUS"))
                .andExpect(status().isBadRequest());
    }

    // ===== 显式更正端点契约（P3-W4-08 / issue #12） =====

    @Test
    void 显式更正成功返回目标摘要() throws Exception {
        when(targetCorrectionService.correct(eq(5L), any(), any()))
                .thenReturn(new TargetCorrectionResponse(9L, "PAY001|2026-11-01", 2,
                        List.of("amount"), "trace-9", null));

        mockMvc.perform(post("/api/v1/ingestion/interface-lines/5/correction")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"55.55\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetId").value(9))
                .andExpect(jsonPath("$.sourceRecordKey").value("PAY001|2026-11-01"))
                .andExpect(jsonPath("$.sourceVersion").value(2))
                .andExpect(jsonPath("$.updatedFields[0]").value("amount"))
                .andExpect(jsonPath("$.traceId").value("trace-9"));
    }

    @Test
    void 显式更正同哈希幂等响应message透出() throws Exception {
        when(targetCorrectionService.correct(eq(5L), any(), any()))
                .thenReturn(new TargetCorrectionResponse(9L, "PAY001|2026-11-01", 2,
                        List.of("amount"), "trace-9", "同哈希更正，返回原处理结果"));

        mockMvc.perform(post("/api/v1/ingestion/interface-lines/5/correction")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"55.55\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceVersion").value(2))
                .andExpect(jsonPath("$.message").value("同哈希更正，返回原处理结果"));
    }

    @Test
    void 显式更正禁止状态返回422统一错误体() throws Exception {
        when(targetCorrectionService.correct(eq(5L), any(), any()))
                .thenThrow(BizException.unprocessable("ING_TARGET_GENERATED_IMMUTABLE",
                        "已入账记录禁止覆盖（accounting_status=GENERATED），不可更正：targetId=9", Map.of()));

        mockMvc.perform(post("/api/v1/ingestion/interface-lines/5/correction")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"55.55\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_TARGET_GENERATED_IMMUTABLE"));
    }
}
