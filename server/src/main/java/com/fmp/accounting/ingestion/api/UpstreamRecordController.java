package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.ingestion.service.UpstreamRecordService;
import com.fmp.accounting.shared.api.BizException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 上游通用接入端点（P3-08，概要设计 §10.2）——以正式接收替换 P1 Stub。
 *
 * <p>{@code POST /api/v1/ingestion/{interfaceCode}/records}：HMAC 认证与最小接口权限
 * 由 {@code UpstreamHmacAuthFilter} 前置完成（401/403），本端点承担幂等、验证与落库：
 * 请求头 {@code Idempotency-Key} 必填（缺失 400）；成功 202 + batchId；
 * 同步校验失败 422（details.errors 一次性完整明细，不创建半批次）；
 * 同键异报文 409。请求体按原始字节接收（payload_hash 与 JSONB 报文均以此为准）。
 *
 * <p>{@code GET /api/v1/ingestion/batches/{batchId}}：批次查询，返回请求状态
 * （RECEIVED/VALIDATED/REJECTED）、记录数、行级状态与错误明细；走内部会话认证。
 */
@Tag(name = "ingestion", description = "数据接入 · 上游通用接口")
@RestController
@RequestMapping("/api/v1/ingestion")
public class UpstreamRecordController {

    private final UpstreamRecordService upstreamRecordService;

    public UpstreamRecordController(UpstreamRecordService upstreamRecordService) {
        this.upstreamRecordService = upstreamRecordService;
    }

    @Operation(summary = "上游推送记录",
            description = "上游客户端 HMAC 签名调用（X-Client-Id/X-Timestamp/X-Nonce/X-Signature）。"
                    + "请求头 Idempotency-Key 必填：同键同报文返回首次结果（202 + 原 batchId），"
                    + "同键不同报文 409；未发布或已停用接口拒收 422；同步校验失败 422 且不创建半批次；"
                    + "成功 202 + batchId（ingest_request.id）。")
    @PostMapping("/{interfaceCode}/records")
    public ResponseEntity<UpstreamReceiveResponse> receive(
            @Parameter(description = "接口编码", example = "PAY_ORDER") @PathVariable String interfaceCode,
            @Parameter(description = "请求级幂等键（同键同报文重放返回首次结果）")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody byte[] rawBody) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw BizException.badRequest("ING_IDEMPOTENCY_KEY_REQUIRED", "请求头 Idempotency-Key 必填");
        }
        UpstreamRecordService.ReceiveOutcome outcome =
                upstreamRecordService.receive(interfaceCode, idempotencyKey, rawBody);
        if (!outcome.accepted()) {
            // 同步校验失败：REJECTED 留痕已提交，这里转统一错误体（一次性完整明细 + batchId 供追踪）
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("errors", outcome.errors());
            details.put("batchId", outcome.batchId());
            throw BizException.unprocessable("ING_RECORDS_INVALID",
                    "接收校验失败（一次性完整明细见 details.errors）", details);
        }
        return ResponseEntity.accepted().body(new UpstreamReceiveResponse(
                outcome.batchId(), outcome.interfaceCode(), outcome.sourceSystem(),
                outcome.status(), outcome.recordCount(), toLineResults(outcome.records()),
                outcome.errorMessage()));
    }

    @Operation(summary = "查询接收批次状态",
            description = "按 batchId（ingest_request.id）返回请求状态（RECEIVED/VALIDATED/REJECTED）、"
                    + "记录数与行级状态；验证失败批次不落头/行，错误明细由 errorMessage 承载。")
    @GetMapping("/batches/{batchId}")
    public IngestBatchResponse batch(
            @Parameter(description = "批次 ID（ingest_request.id）", example = "1") @PathVariable Long batchId) {
        return upstreamRecordService.batch(batchId);
    }

    /** service 行级结果 → API 响应行级摘要 */
    private static List<UpstreamReceiveResponse.LineResult> toLineResults(
            List<UpstreamRecordService.LineResult> records) {
        if (records == null) {
            return null;
        }
        return records.stream()
                .map(line -> new UpstreamReceiveResponse.LineResult(line.lineNo(), line.bizNo(),
                        line.sourceRecordKey(), line.status(), line.message()))
                .toList();
    }
}
