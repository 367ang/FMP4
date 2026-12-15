package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.ingestion.service.IngestionQueryService;
import com.fmp.accounting.shared.api.ListSortSupport;
import com.fmp.accounting.ingestion.service.TargetCorrectionService;
import com.fmp.accounting.ingestion.service.TargetSyncService;
import com.fmp.accounting.ingestion.service.UpstreamRecordService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 上游通用接入端点（P3-08 建链 + P3-05 增强，概要设计 §10.2/§10.3）——以正式接收替换 P1 Stub。
 *
 * <p>{@code POST /api/v1/ingestion/{interfaceCode}/records}：HMAC 认证与最小接口权限
 * 由 {@code UpstreamHmacAuthFilter} 前置完成（401/403），本端点承担幂等、验证与落库：
 * 请求头 {@code Idempotency-Key} 必填（缺失 400）；成功 202 + batchId；
 * 行级隔离验证失败（整批无有效行）422（details.errors 一次性完整明细 + details.batchId，
 * 无效行已留痕、批次完整）；
 * 同键异报文 409。请求体按原始字节接收（payload_hash 与 JSONB 报文均以此为准）。
 * 接收事务提交后同请求线程执行目标同步批（P3-07：按已发布数据规则快照写目标层，
 * 响应 syncStatus/syncMessage 摘要）。
 *
 * <p>{@code GET /api/v1/ingestion/batches/{batchId}}：批次查询，返回请求状态
 * （VALIDATED/SYNCED/SYNC_FAILED/REJECTED）、traceId、头验证明细与行级状态（含结构化 errorDetails）；
 * {@code GET /api/v1/ingestion/batches}：批次概要分页列表（P3-W4-09，接口/状态/接收日期过滤）；
 * {@code GET /api/v1/ingestion/interface-lines}：接口记录行分页查询（批次/状态/接口/业务键/
 * 关键字/日期过滤）；{@code GET /api/v1/ingestion/target-records}：目标记录分页列表（P3-W4-09）；
 * {@code GET /api/v1/ingestion/target-records/{id}}：目标穿透详情（来源行/哈希链路/规则版本/
 * 处理历史，纯只读）。查询端点均走内部会话认证。
 *
 * <p>{@code POST /api/v1/ingestion/interface-lines/{lineId}/correction}：显式更正
 * （P3-W4-08 / issue #12，内部会话认证链 2，非 HMAC——管理操作）。不同报文仅在目标 NEW 时
 * 经本端点递增 source_version 并更新目标；同哈希重推在接收层幂等返回原处理结果，
 * 普通重推一律不覆盖（防覆盖语义见 UpstreamRecordService/TargetSyncLineExecutor）。
 */
@Tag(name = "ingestion", description = "数据接入 · 上游通用接口")
@RestController
@RequestMapping("/api/v1/ingestion")
@Validated
public class UpstreamRecordController {

    /** 接收批次列表可排序字段白名单（{@code GET /api/v1/ingestion/batches}） */
    static final List<String> INGEST_BATCH_SORT_FIELDS = List.of("interfaceCode", "status", "receivedAt");

    /** 目标记录列表可排序字段白名单（{@code GET /api/v1/ingestion/target-records}，ADR-0010） */
    static final List<String> TARGET_RECORD_SORT_FIELDS =
            List.of("accountingDate", "bizNo", "accountingStatus", "targetType", "sourceVersion", "updatedAt");

    private final UpstreamRecordService upstreamRecordService;
    private final TargetSyncService targetSyncService;
    private final TargetCorrectionService targetCorrectionService;
    private final IngestionQueryService ingestionQueryService;

    public UpstreamRecordController(UpstreamRecordService upstreamRecordService,
                                    TargetSyncService targetSyncService,
                                    TargetCorrectionService targetCorrectionService,
                                    IngestionQueryService ingestionQueryService) {
        this.upstreamRecordService = upstreamRecordService;
        this.targetSyncService = targetSyncService;
        this.targetCorrectionService = targetCorrectionService;
        this.ingestionQueryService = ingestionQueryService;
    }

    @Operation(summary = "上游推送记录",
            description = "上游客户端 HMAC 签名调用（X-Client-Id/X-Timestamp/X-Nonce/X-Signature）。"
                    + "请求头 Idempotency-Key 必填：同键同报文返回首次结果（202 + 原 batchId），"
                    + "同键不同报文 409；未发布或已停用接口拒收 422；"
                    + "行级隔离验证：无效行 REJECTED 留痕、有效行 VALIDATED，"
                    + "整批无有效行时 422（details.errors 完整明细 + details.batchId 追溯）；"
                    + "存在有效行 202 + batchId（ingest_request.id，行级摘要含 status/message/errorDetails）。"
                    + "接收事务提交后同请求线程按已发布数据规则快照执行目标层同步（P3-07），"
                    + "响应 syncStatus/syncMessage 携带同步结果摘要，行级同步终态经批次查询获取。")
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
        // 幂等重放一律 202 + 首次批次摘要（status 字段区分，客户端经 batchId 查完整明细）；
        // 仅首次接收且整批无有效行（status=REJECTED）时转 422（无 VALIDATED 参与行，不触发同步批）
        if (!outcome.replayed() && "REJECTED".equals(outcome.status())) {
            // 整批无有效行：REJECTED 留痕已提交，转统一错误体（一次性完整明细 + batchId 供追溯）
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("errors", outcome.errors());
            details.put("batchId", outcome.batchId());
            throw BizException.unprocessable("ING_RECORDS_INVALID",
                    "接收校验失败（一次性完整明细见 details.errors）", details);
        }
        // P3-07 目标同步批：接收事务已提交，同请求线程对本次批次的 VALIDATED 行按已发布
        // 数据规则快照执行同步（版本固定 + 行级事务 + 单行失败隔离）；重放/已同步批次在
        // 同步服务内按请求状态幂等跳过
        TargetSyncService.SyncOutcome sync = targetSyncService.syncBatch(outcome.batchId());
        return ResponseEntity.accepted().body(new UpstreamReceiveResponse(
                outcome.batchId(), outcome.interfaceCode(), outcome.sourceSystem(),
                outcome.status(), outcome.recordCount(), toLineResults(outcome.records()),
                outcome.errorMessage(), sync.syncStatus(), sync.syncMessage()));
    }

    @Operation(summary = "查询接收批次状态",
            description = "按 batchId（ingest_request.id）返回请求状态（VALIDATED/REJECTED）、traceId（空为空串）、"
                    + "头验证明细与行级状态；REJECTED 行携带结构化 errorDetails。")
    @GetMapping("/batches/{batchId}")
    public IngestBatchResponse batch(
            @Parameter(description = "批次 ID（ingest_request.id）", example = "1") @PathVariable Long batchId) {
        return upstreamRecordService.batch(batchId);
    }

    /**
     * 批次分页列表（P3-W4-09 / issue #13）：interfaceCode/status 精确过滤、
     * receivedFrom/receivedTo 接收日期范围（含两端），received_at 倒序 + id 倒序。
     * 行级明细经既有 {@code GET /batches/{batchId}} 查询，列表项仅概要 + 落库行数。
     */
    @Operation(summary = "分页查询接收批次",
            description = "批次概要列表（ingest_request）：interfaceCode/status（VALIDATED/REJECTED/SYNCED/SYNC_FAILED）"
                    + "可选过滤、receivedFrom/receivedTo 为接收日期范围（yyyy-MM-dd，含两端）；"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认接收时间倒序。"
                    + "行级状态、结构化 errorDetails 与 traceId 经单批次详情查询。")
    @GetMapping("/batches")
    public PageResponse<IngestBatchSummaryResponse> listBatches(
            @Parameter(description = "接口编码过滤", example = "PAY_ORDER")
            @RequestParam(required = false) String interfaceCode,
            @Parameter(description = "请求状态过滤", example = "SYNCED")
            @Pattern(regexp = "VALIDATED|REJECTED|SYNCED|SYNC_FAILED",
                    message = "status 仅支持 VALIDATED/REJECTED/SYNCED/SYNC_FAILED")
            @RequestParam(required = false) String status,
            @Parameter(description = "接收日期起（含）", example = "2026-11-01")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            @RequestParam(required = false) LocalDate receivedFrom,
            @Parameter(description = "接收日期止（含）", example = "2026-11-30")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            @RequestParam(required = false) LocalDate receivedTo,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：interfaceCode/status/receivedAt；"
                    + "只传 sortField 默认升序，全空 = 默认接收时间倒序",
                    schema = @Schema(allowableValues = {"interfaceCode", "status", "receivedAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @ParameterObject @Valid PageRequest pageRequest) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, INGEST_BATCH_SORT_FIELDS,
                "ING_SORT_FIELD_INVALID", "ING_SORT_ORDER_INVALID");
        return ingestionQueryService.listBatches(interfaceCode, status, receivedFrom, receivedTo,
                sort.sortField(), sort.sortOrder(), pageRequest);
    }

    /**
     * 显式更正（P3-W4-08 / issue #12）：不同报文仅在目标 NEW 时按显式更正递增 source_version
     * 并更新目标。内部会话认证（安全链 2，非 HMAC——管理操作）；body 为新的行字段值
     * （record 结构与接收一致：发布版本 fields[] 的 fieldCode → 值）。
     * 更正与目标写入同一事务：验证 422（一次性完整明细）/ 禁止状态 422（GENERATED/
     * REV_GENERATED/GENERATED_ERROR 各给明确 message）/ 规则仅插入 409 / 并发 CAS 冲突 409。
     */
    @Operation(summary = "接口记录行显式更正",
            description = "内部会话认证（管理操作）。body 为新的行字段值（fieldCode → 值，结构与接收 records[] "
                    + "元素一致）。仅目标 accounting_status=NEW 允许更正：重执行首次写入规则的最新发布快照"
                    + "（筛选门控/字段传递/符号/金额解析），source_version 递增、tgt_pay_order 按 update_flag "
                    + "字段更新、target_record_history 追加 CORRECTION 记录，全流程同一事务。"
                    + "GENERATED/REV_GENERATED 禁止覆盖 422；GENERATED_ERROR 提示先错误回滚 422；"
                    + "规则声明为仅插入 409；并发版本冲突 409。")
    @PostMapping("/interface-lines/{lineId}/correction")
    public TargetCorrectionResponse correct(
            @Parameter(description = "接口记录行 ID（interface_line.id）", example = "1")
            @PathVariable Long lineId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "新的行字段值（fieldCode → 值）")
            @RequestBody com.fasterxml.jackson.databind.JsonNode body,
            java.security.Principal principal) {
        return targetCorrectionService.correct(lineId, body,
                principal == null ? null : principal.getName());
    }

    @Operation(summary = "分页查询接口记录行",
            description = "概要设计 §10.3 预留端点（P3-W4-09 扩展筛选，原参数不变）：batchId（ingest_request.id）、"
                    + "status（VALIDATED/REJECTED/SYNCED/SYNC_FAILED）、interfaceCode/bizNo 精确、"
                    + "keyword（业务单号或业务唯一键模糊）、receivedFrom/receivedTo 接收日期范围"
                    + "（yyyy-MM-dd，含两端）可选过滤；分页参数 page/pageSize，响应包裹 total/page/pageSize/list，"
                    + "结构化 errorDetails 随行返回。")
    @GetMapping("/interface-lines")
    public PageResponse<InterfaceLineResponse> listLines(
            @Parameter(description = "批次 ID（ingest_request.id）", example = "1")
            @RequestParam(required = false) Long batchId,
            @Parameter(description = "行状态过滤", example = "REJECTED")
            @Pattern(regexp = "VALIDATED|REJECTED|SYNCED|SYNC_FAILED",
                    message = "status 仅支持 VALIDATED/REJECTED/SYNCED/SYNC_FAILED")
            @RequestParam(required = false) String status,
            @Parameter(description = "接口编码过滤", example = "PAY_ORDER")
            @RequestParam(required = false) String interfaceCode,
            @Parameter(description = "业务单号过滤（精确）", example = "PAY20261101001")
            @RequestParam(required = false) String bizNo,
            @Parameter(description = "关键字（业务单号或业务唯一键模糊）", example = "PAY202611")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "接收日期起（含）", example = "2026-11-01")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            @RequestParam(required = false) LocalDate receivedFrom,
            @Parameter(description = "接收日期止（含）", example = "2026-11-30")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            @RequestParam(required = false) LocalDate receivedTo,
            @ParameterObject @Valid PageRequest pageRequest) {
        return ingestionQueryService.listLines(batchId, status, interfaceCode, bizNo, keyword,
                receivedFrom, receivedTo, pageRequest);
    }

    /**
     * 目标记录分页列表（P3-W4-09 / issue #13）：targetType/accountingStatus/bizNo/sourceRecordKey
     * 精确过滤、accountingDateFrom/To 会计日期范围（含两端），accounting_date 倒序 + id 倒序。
     * 目标 → 来源的穿透展示经详情端点（{@code GET /target-records/{id}}）。
     */
    @Operation(summary = "分页查询目标记录",
            description = "目标记录（target_record 统一控制字段）列表：targetType/accountingStatus"
                    + "（NEW/NO_POSTING/GENERATED/GENERATED_ERROR/REV_GENERATED）/bizNo/sourceRecordKey 精确、"
                    + "accountingDateFrom/To 会计日期范围（yyyy-MM-dd，含两端）可选过滤；"
                    + "默认按会计日期倒序分页。金额等业务字段与来源穿透经详情端点查询。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认会计日期倒序。")
    @GetMapping("/target-records")
    public PageResponse<TargetRecordResponse> listTargetRecords(
            @Parameter(description = "目标业务类型过滤", example = "PAY_ORDER")
            @RequestParam(required = false) String targetType,
            @Parameter(description = "入账状态过滤", example = "NEW")
            @Pattern(regexp = "NEW|NO_POSTING|GENERATED|GENERATED_ERROR|REV_GENERATED",
                    message = "accountingStatus 仅支持 NEW/NO_POSTING/GENERATED/GENERATED_ERROR/REV_GENERATED")
            @RequestParam(required = false) String accountingStatus,
            @Parameter(description = "会计日期起（含）", example = "2026-01-01")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            @RequestParam(required = false) LocalDate accountingDateFrom,
            @Parameter(description = "会计日期止（含）", example = "2026-01-31")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            @RequestParam(required = false) LocalDate accountingDateTo,
            @Parameter(description = "业务单号过滤（精确）", example = "PAY20260115001")
            @RequestParam(required = false) String bizNo,
            @Parameter(description = "业务唯一键过滤（精确）", example = "PAY20260115001|2026-01-15")
            @RequestParam(required = false) String sourceRecordKey,
            @Parameter(description = "排序字段（enum 白名单，非法 400）："
                    + "accountingDate/bizNo/accountingStatus/targetType/sourceVersion/updatedAt；"
                    + "只传 sortField 默认升序，全空 = 默认会计日期倒序",
                    schema = @Schema(allowableValues = {"accountingDate", "bizNo", "accountingStatus",
                            "targetType", "sourceVersion", "updatedAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @ParameterObject @Valid PageRequest pageRequest) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, TARGET_RECORD_SORT_FIELDS,
                "ING_SORT_FIELD_INVALID", "ING_SORT_ORDER_INVALID");
        return ingestionQueryService.listTargetRecords(targetType, accountingStatus,
                accountingDateFrom, accountingDateTo, bizNo, sourceRecordKey,
                sort.sortField(), sort.sortOrder(), pageRequest);
    }

    /**
     * 目标穿透详情（P3-W4-09 / issue #13）：目标记录全字段 + 来源接口行（原始报文/规范化值/
     * 业务唯一键/行级报文哈希）+ 请求级 payload_hash + 业务扩展字段 + 处理历史
     * （数据规则编码/名称 + 发布版本号）。纯只读。
     */
    @Operation(summary = "查询目标穿透详情",
            description = "目标 → 来源完整链路：target_record 全字段、来源接口行（line_payload 原始报文、"
                    + "line_values 规范化值、source_record_key、行级 payload_hash）、请求级 payload_hash"
                    + "（ingest_request）、业务扩展字段（金额十进制字符串）与 target_record_history 处理历史"
                    + "（operation/source_version/input_line_hash/数据规则编码与发布版本号，id 升序时间线）。")
    @GetMapping("/target-records/{id}")
    public TargetRecordDetailResponse targetRecordDetail(
            @Parameter(description = "目标记录 ID（target_record.id）", example = "1") @PathVariable Long id) {
        return ingestionQueryService.targetRecordDetail(id);
    }

    /** service 行级结果 → API 响应行级摘要（REJECTED/DUPLICATE 行含结构化 errorDetails） */
    private static List<UpstreamReceiveResponse.LineResult> toLineResults(
            List<UpstreamRecordService.LineResult> records) {
        if (records == null) {
            return null;
        }
        return records.stream()
                .map(line -> new UpstreamReceiveResponse.LineResult(line.lineNo(), line.bizNo(),
                        line.sourceRecordKey(), line.status(), line.message(), line.errorDetails()))
                .toList();
    }
}
