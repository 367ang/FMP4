package com.fmp.accounting.ingestion.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fmp.accounting.ingestion.api.IngestBatchResponse;
import com.fmp.accounting.ingestion.api.InterfaceLineResponse;
import com.fmp.accounting.ingestion.domain.IngestRequest;
import com.fmp.accounting.ingestion.domain.InterfaceDef;
import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import com.fmp.accounting.ingestion.domain.InterfaceHeader;
import com.fmp.accounting.ingestion.domain.InterfaceLine;
import com.fmp.accounting.ingestion.domain.InterfaceVersion;
import com.fmp.accounting.ingestion.domain.SourceRecordKeyBuilder;
import com.fmp.accounting.ingestion.infra.IngestRequestMapper;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceHeaderMapper;
import com.fmp.accounting.ingestion.infra.InterfaceLineMapper;
import com.fmp.accounting.ingestion.infra.InterfaceVersionMapper;
import com.fmp.accounting.masterdata.service.ValueSetReadService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.CanonicalJson;
import com.fmp.accounting.shared.support.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 上游接入接收用例（P3-08 建链 + P3-05 行级隔离验证 + P3-W4-10 统一管线，概要设计 §10.2 端点契约 /
 * §11.3 验证口径 / §8.2 请求幂等）。HTTPS Controller 与 Kafka Listener 共用 {@link #receive} 入口：
 * 验证、幂等、双重防重、错误明细与落库口径单源，Kafka 链不复制第二套语义。
 *
 * <p>接收流程（单个 {@code @Transactional} 事务，§8.3 终态一次落库）：
 * 接口状态检查（未发布/已停用拒收）→ 取当前发布版本（只依据 interface_version.content_json，
 * 禁止回查 interface_field_def 草稿表——账务红线第 4 条）→ 请求级幂等四态判定 →
 * 按发布版本逐行隔离验证（一次性保存全部不符合项，§11.3）：
 * 头验证失败 → 头落 REJECTED + error_details；行验证失败 → 行落库 REJECTED + error_details
 * （无效行留痕，不再丢弃）；验证通过的行落 VALIDATED（待同步）。请求状态只由行判定：
 * 存在 ≥1 个 VALIDATED 行 → VALIDATED；全部行 REJECTED（或无行可收）→ REJECTED。
 * 不写目标层（目标同步归数据规则票）。
 *
 * <p>行级重复（均不入库，概要 §10.2 不覆盖已有数据；两类 message/errorDetails 可区分）：
 * <ul>
 *   <li>请求内重复：同请求两条 record 组合出相同 source_record_key，先到行 VALIDATED，
 *       后到行记 DUPLICATE（rule=DUPLICATE_IN_REQUEST）；</li>
 *   <li>跨请求已存在：行落库 {@code insertOnConflictDoNothing} 冲突
 *       （uk_interface_line_source 兜底），该行记 DUPLICATE（rule=DUPLICATE_KEY_EXISTS）。
 *       P3-08 行级哈希（interface_line.payload_hash，库端表达式同源）比对：
 *       同哈希 → 「同哈希重推，返回原处理结果」（不新增或重复更新目标事实，即使规则
 *       声明允许更正）；不同哈希 → 「报文不同，普通重推不覆盖，请走显式更正」。</li>
 * </ul>
 * 重复行由响应行级摘要与请求 error_message 摘要承载，批次内落库行仅 VALIDATED/REJECTED 两态。
 *
 * <p>幂等四态（键 = source_system + interface_code + Idempotency-Key，V14 部分唯一索引兜底并发）：
 * <table border="1">
 *   <tr><th>命中情况</th><th>payload_hash 比对</th><th>结果</th></tr>
 *   <tr><td>命中既有请求</td><td>相同</td><td>202 + 原 batchId（首次结果重放）</td></tr>
 *   <tr><td>命中既有请求</td><td>不同</td><td>409 ING_REQUEST_PAYLOAD_CONFLICT</td></tr>
 *   <tr><td>未命中插入成功</td><td>-</td><td>正常接收流程</td></tr>
 *   <tr><td>插入 0 行（并发同键）</td><td>重查后同上比对</td><td>同哈希重放 / 异哈希 409</td></tr>
 * </table>
 *
 * <p>响应语义：status=VALIDATED → 202 + 批次摘要（行级 status/message/errorDetails）；
 * status=REJECTED → 422，details.errors 为完整结构化明细、details.batchId 供追溯
 * （无效行已留痕，批次是完整的）。幂等重放一律 202 + 首次批次摘要（status 字段区分，
 * 客户端经 batchId 查完整明细）。
 *
 * <p>结构化错误明细（errors[] 每项）：fieldCode/rule/message 对齐
 * {@link InterfaceDefService#fieldError} 并扩展 recordIndex（行序号 1 起，头错误为 0）、
 * fieldPath（如 {@code records[2].amount} 或 {@code header.orgCode}，数组下标与报文一致）。
 *
 * <p>traceId：接收时写入 ingest_request.trace_id（shared/support/TraceContext 当前值，空则 NULL），
 * 批次查询响应透出（空转空串）。红线：payload_hash 为请求体原始字节 SHA-256（字节级同报文判定，
 * 不做 JSON 规范化）；DECIMAL 字段必须是 JSON 字符串且可解析 BigDecimal，收到 JSON number 报错
 * （禁止浮点）；密钥与签名值不落任何日志（红线 10）。
 */
@Service
public class UpstreamRecordService {

    private static final Logger log = LoggerFactory.getLogger(UpstreamRecordService.class);

    /** 配置状态（复用 rule 模块 ConfigStatus 字符串值，与 interface_def.status 存储一致） */
    private static final String DRAFT = "DRAFT";
    private static final String FROZEN = "FROZEN";
    private static final String DISABLED = "DISABLED";

    /** 请求终态（§8.3：同步通道一次落库，无中间态） */
    private static final String STATUS_VALIDATED = "VALIDATED";
    private static final String STATUS_REJECTED = "REJECTED";

    /** 行级业务重复标记（不入库，仅响应与请求 error_message 摘要承载） */
    private static final String LINE_DUPLICATE = "DUPLICATE";

    /** 结构化明细重复错误码：请求内重复 / 跨请求业务键已存在（两类 message 可区分） */
    private static final String RULE_DUPLICATE_IN_REQUEST = "DUPLICATE_IN_REQUEST";
    private static final String RULE_DUPLICATE_KEY_EXISTS = "DUPLICATE_KEY_EXISTS";

    /** ingest_request.error_message 列宽（VARCHAR(1024)） */
    private static final int ERROR_MESSAGE_MAX = 1024;

    /** ingest_request.idempotency_key 列宽（VARCHAR(160)） */
    private static final int IDEMPOTENCY_KEY_MAX = 160;

    private final InterfaceDefMapper interfaceDefMapper;
    private final InterfaceVersionMapper interfaceVersionMapper;
    private final IngestRequestMapper requestMapper;
    private final InterfaceHeaderMapper headerMapper;
    private final InterfaceLineMapper lineMapper;
    private final ValueSetReadService valueSetReadService;
    private final ObjectMapper objectMapper;

    public UpstreamRecordService(InterfaceDefMapper interfaceDefMapper,
                                 InterfaceVersionMapper interfaceVersionMapper,
                                 IngestRequestMapper requestMapper,
                                 InterfaceHeaderMapper headerMapper,
                                 InterfaceLineMapper lineMapper,
                                 ValueSetReadService valueSetReadService,
                                 ObjectMapper objectMapper) {
        this.interfaceDefMapper = interfaceDefMapper;
        this.interfaceVersionMapper = interfaceVersionMapper;
        this.requestMapper = requestMapper;
        this.headerMapper = headerMapper;
        this.lineMapper = lineMapper;
        this.valueSetReadService = valueSetReadService;
        this.objectMapper = objectMapper;
    }

    /**
     * 接收结果：status=REJECTED 表示整批无有效行（errors 完整明细，Controller 转 422，
     * 此时事务已正常提交 REJECTED 留痕——catch-rethrow 会回滚留痕行，故用结果对象回传）。
     * replayed=true 表示幂等重放（返回首次结果，records 行级摘要不再重建）。
     */
    public record ReceiveOutcome(
            boolean replayed,
            Long batchId,
            String interfaceCode,
            String sourceSystem,
            String status,
            Integer recordCount,
            List<LineResult> records,
            String errorMessage,
            List<Map<String, Object>> errors) {
    }

    /**
     * 行级接收结果：VALIDATED 已入库 / REJECTED 验证失败已入库（errorDetails 明细）/
     * DUPLICATE 业务级重复未入库（errorDetails 指明请求内重复或跨请求已存在）。
     */
    public record LineResult(
            Integer lineNo,
            String bizNo,
            String sourceRecordKey,
            String status,
            String message,
            List<Map<String, Object>> errorDetails) {
    }

    /**
     * Kafka 消费定位（服务层参数，非 API 契约）：Kafka Listener 传入 topic/partition/offset，
     * 落库写入 ingest_request 的 kafka_* 列（V14 列注释语义：HTTPS 通道为空）。
     */
    public record KafkaLocator(String topic, int partition, long offset) {
    }

    /**
     * 接收一次上游投递（HTTPS：POST /api/v1/ingestion/{interfaceCode}/records，无 Kafka 定位）。
     */
    @Transactional
    public ReceiveOutcome receive(String interfaceCode, String idempotencyKey, byte[] rawBody) {
        return receive(interfaceCode, idempotencyKey, rawBody, null);
    }

    /**
     * 接收一次上游投递（统一管线入口：HTTPS Controller 与 Kafka Listener 共用，
     * 验证/幂等/防重/落库口径单源，不复制第二套语义）。
     *
     * @param interfaceCode  路径或消息信封中的接口编码
     * @param idempotencyKey 请求级幂等键（HTTPS 为 Idempotency-Key 头；Kafka 为合成定位键）
     * @param rawBody        报文原始字节（payload_hash 与 JSONB 报文均以此为准）
     * @param kafkaLocator   Kafka 消费定位（Kafka 链传入；HTTPS 链传 null，kafka_* 列留空）
     */
    @Transactional
    public ReceiveOutcome receive(String interfaceCode, String idempotencyKey, byte[] rawBody,
                                  KafkaLocator kafkaLocator) {
        if (idempotencyKey.length() > IDEMPOTENCY_KEY_MAX) {
            throw BizException.badRequest("ING_IDEMPOTENCY_KEY_INVALID",
                    "Idempotency-Key 长度超过 " + IDEMPOTENCY_KEY_MAX + " 字符上限");
        }

        // 1) 报文解析：非合法 JSON 无法落 JSONB，400 不留痕
        JsonNode root;
        try {
            root = objectMapper.readTree(new String(rawBody, StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.info("上游接收报文非合法 JSON, interfaceCode={}", interfaceCode);
            throw BizException.badRequest("ING_PAYLOAD_INVALID", "请求体不是合法 JSON，无法接收");
        }
        if (!root.isObject()) {
            throw BizException.badRequest("ING_PAYLOAD_INVALID", "请求体须为 JSON 对象");
        }

        // 2) 信封 sourceSystem：幂等键三元组的一部分，缺失时无法落痕，直接 422
        JsonNode sourceSystemNode = root.get("sourceSystem");
        if (sourceSystemNode == null || !sourceSystemNode.isTextual()
                || InterfaceDefService.isBlank(sourceSystemNode.textValue())) {
            throw BizException.unprocessable("ING_RECORDS_INVALID", "接收校验失败（一次性完整明细见 details.errors）",
                    Map.of("errors", List.of(InterfaceDefService.fieldError(
                            "", "SOURCE_SYSTEM_REQUIRED", "sourceSystem 必输"))));
        }

        // 3) 接口存在性与发布状态：不存在 404；DRAFT/DISABLED 分别给明确错误（拒收）
        InterfaceDef def = interfaceDefMapper.selectByCode(interfaceCode)
                .orElseThrow(() -> BizException.notFound("ING_INTERFACE_NOT_FOUND",
                        "接口不存在：" + interfaceCode));
        if (DRAFT.equals(def.status())) {
            throw BizException.unprocessable("ING_INTERFACE_NOT_PUBLISHED",
                    "接口未发布（DRAFT），请先发布后再推送：" + interfaceCode, Map.of());
        }
        if (DISABLED.equals(def.status())) {
            throw BizException.unprocessable("ING_INTERFACE_DISABLED",
                    "接口已停用（DISABLED），拒绝接收：" + interfaceCode, Map.of());
        }
        if (!FROZEN.equals(def.status())) {
            throw BizException.unprocessable("ING_INTERFACE_NOT_PUBLISHED",
                    "接口当前状态不可接收：" + interfaceCode + ", status=" + def.status(), Map.of());
        }

        // 4) 当前发布版本（version_no 倒序首行）；验证只依据 content_json（红线 4：运行时
        //    不回查 interface_field_def 草稿表——草稿变更不影响已发布接口的接收口径）
        String sourceSystem = sourceSystemNode.textValue();
        List<InterfaceVersion> versions = interfaceVersionMapper.selectByInterfaceId(def.id());
        if (versions.isEmpty()) {
            throw BizException.unprocessable("ING_INTERFACE_NOT_PUBLISHED",
                    "接口无已发布版本，拒绝接收：" + interfaceCode, Map.of());
        }
        List<InterfaceFieldDef> fields = parsePublishedFields(objectMapper, versions.get(0).contentJson());

        // 5) 请求级幂等四态判定（payload_hash = 原始字节 SHA-256）
        String payloadHash = CanonicalJson.sha256Hex(rawBody);
        IngestRequest existing = requestMapper.findByIdempotencyKey(sourceSystem, interfaceCode, idempotencyKey);
        if (existing != null) {
            return resolveIdempotent(existing, payloadHash);
        }

        // 6) 头/行逐行隔离验证（§11.3 一次性保存全部不符合项；纯内存阶段，落库顺序见下）
        JsonNode headerNode = root.get("header");
        JsonNode recordsNode = root.get("records");
        Map<String, Set<String>> valueSetItems = loadValueSetItems(valueSetReadService, fields);
        var headerValidation = validateAndNormalize("HEADER",
                headerNode == null || headerNode.isNull() ? objectMapper.createObjectNode() : headerNode,
                fields, valueSetItems);
        // 头错误明细归属：recordIndex=0、fieldPath=header.<fieldCode>
        List<Map<String, Object>> headerErrorDetails =
                wrapFieldErrors(headerValidation.errors(), 0, "header");
        List<Map<String, Object>> batchErrors = new ArrayList<>(headerErrorDetails);

        // 行验证（内存）：rowErrors 非空 = 失败行（无唯一键可组合，落库阶段占位留痕）；
        // 通过候选行按发布版本唯一键组合 source_record_key
        List<PendingLine> pendingLines = new ArrayList<>();
        if (recordsNode == null || !recordsNode.isArray() || recordsNode.isEmpty()) {
            batchErrors.add(errorDetail(null, null, "", "RECORDS_REQUIRED", "records 须为非空数组"));
        } else {
            for (int i = 0; i < recordsNode.size(); i++) {
                JsonNode record = recordsNode.get(i);
                int recordIndex = i + 1;
                if (!record.isObject()) {
                    List<Map<String, Object>> rowErrors = List.of(errorDetail(recordIndex,
                            "records[" + i + "]", "", "RECORD_INVALID", "records[" + i + "] 须为 JSON 对象"));
                    batchErrors.addAll(rowErrors);
                    pendingLines.add(new PendingLine(recordIndex, record, rowErrors, null, null));
                    continue;
                }
                var validation = validateAndNormalize("LINE", record, fields, valueSetItems);
                List<Map<String, Object>> rowErrors =
                        wrapFieldErrors(validation.errors(), recordIndex, "records[" + i + "]");
                batchErrors.addAll(rowErrors);
                String sourceRecordKey = rowErrors.isEmpty()
                        ? SourceRecordKeyBuilder.build(fields, toValueMap(validation.normalized()))
                        : null;
                pendingLines.add(new PendingLine(recordIndex, record, rowErrors,
                        validation.normalized(), sourceRecordKey));
            }
        }

        // 7) 请求终态落库（§8.3 同事务直写终态）。状态只由行判定（头失败不影响行隔离）：
        //    存在 ≥1 个通过候选行 → VALIDATED（含落库阶段全部转 DUPLICATE 的边界）；
        //    全部行 REJECTED / 无行可收 → REJECTED
        boolean anyValidatedCandidate =
                pendingLines.stream().anyMatch(line -> line.sourceRecordKey() != null);
        String requestStatus = anyValidatedCandidate ? STATUS_VALIDATED : STATUS_REJECTED;
        IngestRequest request = newIngestRequest(sourceSystem, interfaceCode, idempotencyKey,
                rawBody, payloadHash, requestStatus, null, kafkaLocator);
        if (requestMapper.insertOnConflictDoNothing(request) == 0) {
            // 并发同键兜底（部分唯一索引）：插入 0 行 = 重查后按同哈希重放 / 异哈希 409
            IngestRequest first = requestMapper.findByIdempotencyKey(sourceSystem, interfaceCode, idempotencyKey);
            if (first == null) {
                throw new IllegalStateException("请求级幂等插入失败且重查不可见：" + idempotencyKey);
            }
            return resolveIdempotent(first, payloadHash);
        }

        // 8) 头落库：验证失败 REJECTED + error_details（无效头留痕）；成功 VALIDATED
        InterfaceHeader header = new InterfaceHeader();
        header.setRequestId(request.getId());
        header.setInterfaceCode(interfaceCode);
        header.setSourceSystem(sourceSystem);
        header.setHeaderValues(headerValidation.normalized().toString());
        header.setStatus(headerErrorDetails.isEmpty() ? STATUS_VALIDATED : STATUS_REJECTED);
        header.setErrorMessage(headerErrorDetails.isEmpty() ? null
                : truncate("头验证拒绝 " + headerErrorDetails.size() + " 项："
                        + headerErrorDetails.get(0).get("message")));
        header.setErrorDetails(headerErrorDetails.isEmpty() ? null : toJson(headerErrorDetails));
        headerMapper.insert(header);

        // 9) 行逐行落库（行级隔离：失败行 REJECTED 留痕不丢弃；成功行业务防重唯一索引兜底）
        List<LineResult> lineResults = new ArrayList<>();
        int rejectedLines = 0;
        int duplicatesInRequest = 0;
        int duplicatesExisting = 0;
        // 请求内重复判定：sourceRecordKey → 先到行号（首个出现即登记，与落库结果无关）
        Map<String, Integer> seenKeys = new HashMap<>();
        for (PendingLine pending : pendingLines) {
            int lineNo = pending.recordIndex();
            if (pending.sourceRecordKey() == null) {
                // 验证失败行：占位键 INVALID|batchId|lineNo 三段唯一（不与任何有效行冲突），
                // 原始报文与部分规范化值照存，结构化明细落 error_details 供批次查询
                rejectedLines++;
                String placeholderKey = "INVALID|" + request.getId() + "|" + lineNo;
                InterfaceLine line = new InterfaceLine();
                line.setHeaderId(header.getId());
                line.setInterfaceCode(interfaceCode);
                line.setLineNo(lineNo);
                line.setBizNo(bizNoOf(pending.record(), placeholderKey));
                line.setSourceRecordKey(placeholderKey);
                line.setLinePayload(pending.record().toString());
                line.setLineValues(pending.normalized() == null ? "{}" : pending.normalized().toString());
                line.setStatus(STATUS_REJECTED);
                line.setErrorMessage(truncate("验证拒绝 " + pending.rowErrors().size() + " 项："
                        + pending.rowErrors().get(0).get("message")));
                line.setErrorDetails(toJson(pending.rowErrors()));
                lineMapper.insertOnConflictDoNothing(line);
                lineResults.add(new LineResult(lineNo, line.getBizNo(), placeholderKey,
                        STATUS_REJECTED, line.getErrorMessage(), pending.rowErrors()));
                continue;
            }
            String sourceRecordKey = pending.sourceRecordKey();
            String bizNo = bizNoOf(pending.record(), sourceRecordKey);
            Integer firstLineNo = seenKeys.putIfAbsent(sourceRecordKey, lineNo);
            if (firstLineNo != null) {
                // 请求内重复：同请求后到行，不重复入库（先到行已登记）
                duplicatesInRequest++;
                List<Map<String, Object>> duplicateErrors = List.of(errorDetail(lineNo,
                        "records[" + (lineNo - 1) + "]", "", RULE_DUPLICATE_IN_REQUEST,
                        "请求内重复：与本请求第 " + firstLineNo + " 行业务唯一键相同，本行未入库"));
                lineResults.add(new LineResult(lineNo, bizNo, sourceRecordKey, LINE_DUPLICATE,
                        "请求内业务唯一键重复，本行未重复入库", duplicateErrors));
                continue;
            }
            InterfaceLine line = new InterfaceLine();
            line.setHeaderId(header.getId());
            line.setInterfaceCode(interfaceCode);
            line.setLineNo(lineNo);
            line.setBizNo(bizNo);
            line.setSourceRecordKey(sourceRecordKey);
            line.setLinePayload(pending.record().toString());
            line.setLineValues(pending.normalized().toString());
            line.setStatus(STATUS_VALIDATED);
            if (lineMapper.insertOnConflictDoNothing(line) == 1) {
                lineResults.add(new LineResult(lineNo, bizNo, sourceRecordKey, STATUS_VALIDATED, null, null));
            } else {
                // 跨请求已存在：业务防重唯一索引兜底，不覆盖已有数据（概要 §10.2）。
                // P3-08 行级哈希比对（库端表达式同源）：同哈希 → 幂等重放语义（返回原处理结果，
                // 不新增或重复更新目标事实，即使规则声明允许更正）；不同哈希 → 普通重推不覆盖，
                // 提示走显式更正端点（票据 08）
                duplicatesExisting++;
                InterfaceLine existingLine = lineMapper.findByInterfaceAndKey(interfaceCode, sourceRecordKey);
                boolean sameHash = existingLine != null
                        && lineMapper.computePayloadHash(pending.record().toString())
                        .equals(existingLine.getPayloadHash());
                lineResults.add(new LineResult(lineNo, bizNo, sourceRecordKey, LINE_DUPLICATE,
                        sameHash ? "同哈希重推，返回原处理结果" : "报文不同，普通重推不覆盖，请走显式更正",
                        List.of(errorDetail(lineNo, "records[" + (lineNo - 1) + "]", "",
                                RULE_DUPLICATE_KEY_EXISTS,
                                sameHash
                                        ? "同哈希重推：业务唯一键已存在且报文哈希一致，返回原处理结果，不新增或重复更新目标事实"
                                        : "报文不同，普通重推不覆盖：业务唯一键已存在且报文哈希不一致，请走显式更正端点（目标为 NEW 时）"))));
            }
        }

        // 10) 摘要留痕：拒绝/重复行数；无行可数（如 records 缺失）时取请求级首条错误说明
        String errorMessage = buildSummary(rejectedLines, duplicatesInRequest, duplicatesExisting);
        if (errorMessage == null && !batchErrors.isEmpty()) {
            errorMessage = truncate("接收校验拒绝：" + batchErrors.get(0).get("message"));
        }
        if (errorMessage != null) {
            requestMapper.updateErrorMessage(request.getId(), errorMessage);
        }
        log.info("上游接收落库完成, interfaceCode={}, batchId={}, status={}, 行数={}, 拒绝行={}, "
                        + "请求内重复={}, 业务键已存在={}",
                interfaceCode, request.getId(), requestStatus, lineResults.size(),
                rejectedLines, duplicatesInRequest, duplicatesExisting);
        // status=REJECTED 时 errors 为完整结构化明细（Controller 转 422 details.errors）；202 不携带
        return new ReceiveOutcome(false, request.getId(), interfaceCode, sourceSystem,
                requestStatus, lineResults.size(), lineResults, errorMessage,
                STATUS_REJECTED.equals(requestStatus) ? batchErrors : null);
    }

    /**
     * 批次查询（GET /api/v1/ingestion/batches/{batchId}，P3-05 增强）：请求状态 + 行级状态 +
     * 行级结构化错误明细（REJECTED 行）+ 头验证明细（headerErrorDetails）+ traceId（空转空串）。
     * DUPLICATE 行不入库（由首次响应行级摘要与请求 error_message 摘要承载），
     * 库中落库行仅 VALIDATED/REJECTED 两态。
     */
    @Transactional(readOnly = true)
    public IngestBatchResponse batch(Long batchId) {
        IngestRequest request = requestMapper.findById(batchId);
        if (request == null) {
            throw BizException.notFound("ING_BATCH_NOT_FOUND", "接收批次不存在：batchId=" + batchId);
        }
        List<IngestBatchResponse.LineStatus> lines = lineMapper.selectByRequestId(batchId).stream()
                .map(line -> new IngestBatchResponse.LineStatus(line.getId(), line.getLineNo(),
                        line.getBizNo(), line.getSourceRecordKey(), line.getStatus(), line.getErrorMessage(),
                        parseErrorDetails(line.getErrorDetails())))
                .toList();
        InterfaceHeader header = headerMapper.findByRequestId(batchId);
        List<Map<String, Object>> headerErrorDetails =
                header == null ? null : parseErrorDetails(header.getErrorDetails());
        return new IngestBatchResponse(request.getId(), request.getInterfaceCode(),
                request.getSourceSystem(), request.getStatus(), request.getErrorMessage(),
                request.getTraceId() == null ? "" : request.getTraceId(), headerErrorDetails,
                request.getReceivedAt(), lines);
    }

    /**
     * interface-lines 分页查询（GET /api/v1/ingestion/interface-lines，P3-05 新增，
     * 概要设计 §10.3 预留端点）：batchId（ingest_request.id）/status（VALIDATED/REJECTED）
     * 可选过滤 + 服务端分页（PageRequest/PageResponse 仓库惯例）。
     */
    @Transactional(readOnly = true)
    public PageResponse<InterfaceLineResponse> listLines(Long batchId, String status, PageRequest pageRequest) {
        long total = lineMapper.countPage(batchId, status);
        List<InterfaceLineResponse> list = lineMapper
                .selectPage(batchId, status, pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(line -> new InterfaceLineResponse(line.getId(), line.getRequestId(),
                        line.getInterfaceCode(), line.getLineNo(), line.getBizNo(),
                        line.getSourceRecordKey(), line.getStatus(), line.getErrorMessage(),
                        parseErrorDetails(line.getErrorDetails()), line.getReceivedAt()))
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    // ===== 幂等与私有辅助 =====

    /** 幂等命中判定：同键同哈希返回首次结果（重放）；同键异哈希 409（数据库唯一约束兜底防覆盖） */
    private ReceiveOutcome resolveIdempotent(IngestRequest existing, String payloadHash) {
        if (!existing.getPayloadHash().equals(payloadHash)) {
            throw BizException.conflict("ING_REQUEST_PAYLOAD_CONFLICT",
                    "同一幂等键已绑定不同报文，拒绝覆盖：batchId=" + existing.getId());
        }
        // 行级摘要不再重建（首次响应已返回）；recordCount 取库中落库行数
        return new ReceiveOutcome(true, existing.getId(), existing.getInterfaceCode(),
                existing.getSourceSystem(), existing.getStatus(),
                lineMapper.selectByRequestId(existing.getId()).size(), null,
                existing.getErrorMessage(), null);
    }

    /**
     * 发布版本 content_json 的 fields[] 反序列化为轻量字段定义（结构见 InterfaceDefService.fieldContent）。
     * P3-W4-08 起包级静态：显式更正服务复用同款解析（不复制实现，验证口径单源）。
     */
    static List<InterfaceFieldDef> parsePublishedFields(ObjectMapper objectMapper, String contentJson) {
        try {
            JsonNode content = objectMapper.readTree(contentJson);
            List<InterfaceFieldDef> fields = new ArrayList<>();
            for (JsonNode fieldNode : content.get("fields")) {
                fields.add(objectMapper.treeToValue(fieldNode, InterfaceFieldDef.class));
            }
            return fields;
        } catch (Exception e) {
            throw new IllegalStateException("发布版本 content_json 解析失败：" + e.getMessage(), e);
        }
    }

    /**
     * 发布版本引用的全部值集项（valueSetCode → 有效值项编码集），枚举校验一次加载。
     * P3-W4-08 起包级静态：显式更正服务复用同款加载。
     */
    static Map<String, Set<String>> loadValueSetItems(ValueSetReadService valueSetReadService,
                                                      List<InterfaceFieldDef> fields) {
        Map<String, Set<String>> items = new HashMap<>();
        for (InterfaceFieldDef field : fields) {
            String valueSetCode = field.valueSetCode();
            if (InterfaceDefService.isBlank(valueSetCode) || items.containsKey(valueSetCode)) {
                continue;
            }
            Set<String> codes = new HashSet<>();
            valueSetReadService.findByCode(valueSetCode).ifPresent(
                    valueSet -> valueSetReadService.listItems(valueSet.id()).stream()
                            .filter(item -> Boolean.TRUE.equals(item.enabled()))
                            .forEach(item -> codes.add(item.itemCode())));
            items.put(valueSetCode, codes);
        }
        return items;
    }

    /**
     * 字段值逐字段验证 + 规范化（概要设计 §11.3，纯函数便于单测）：
     * 必输、类型（CHAR/NUMBER/DECIMAL/DATE/BOOLEAN）、长度/精度、枚举（CHAR + valueSetCode）、
     * 业务唯一键字段齐备。错误明细结构（fieldCode/rule/message）与发布前校验一致。
     */
    static FieldValidation validateAndNormalize(String scope, JsonNode values, List<InterfaceFieldDef> fields,
                                                Map<String, Set<String>> valueSetItems) {
        List<Map<String, String>> errors = new ArrayList<>();
        ObjectNode normalized = new ObjectNode(JsonNodeFactory.instance);
        String scopeLabel = "HEADER".equals(scope) ? "头字段" : "行字段";
        if (!values.isObject()) {
            errors.add(InterfaceDefService.fieldError("", "VALUES_INVALID", scopeLabel + "值须为 JSON 对象"));
            return new FieldValidation(errors, normalized);
        }
        for (InterfaceFieldDef field : fields) {
            if (!scope.equals(field.scope())) {
                continue;
            }
            String fieldCode = field.fieldCode();
            JsonNode value = values.get(fieldCode);
            boolean missing = value == null || value.isNull()
                    || (value.isTextual() && InterfaceDefService.isBlank(value.textValue()));
            if (missing) {
                if (Boolean.TRUE.equals(field.required())) {
                    errors.add(InterfaceDefService.fieldError(fieldCode, "REQUIRED",
                            scopeLabel + "必输：" + fieldCode));
                }
                if (Boolean.TRUE.equals(field.uniqueKeyFlag())) {
                    errors.add(InterfaceDefService.fieldError(fieldCode, "UNIQUE_KEY_FIELD_REQUIRED",
                            "业务唯一键字段值缺失：" + fieldCode));
                }
                continue;
            }
            Map<String, String> rule = validateTypedValue(field, value, valueSetItems);
            if (rule != null) {
                errors.add(rule);
                continue;
            }
            normalizeTypedValue(normalized, field, value);
        }
        return new FieldValidation(errors, normalized);
    }

    record FieldValidation(List<Map<String, String>> errors, ObjectNode normalized) {
    }

    /** 单字段类型校验（返回 null 通过，否则错误明细） */
    private static Map<String, String> validateTypedValue(InterfaceFieldDef field, JsonNode value,
                                                          Map<String, Set<String>> valueSetItems) {
        String fieldCode = field.fieldCode();
        switch (field.fieldType()) {
            case "CHAR" -> {
                if (!value.isTextual()) {
                    return InterfaceDefService.fieldError(fieldCode, "TYPE_INVALID",
                            "CHAR 字段须为字符串：" + fieldCode);
                }
                String text = value.textValue();
                if (field.length() != null && text.length() > field.length()) {
                    return InterfaceDefService.fieldError(fieldCode, "LENGTH_EXCEEDED",
                            "CHAR 字段超长（上限 " + field.length() + "）：" + fieldCode);
                }
                if (!InterfaceDefService.isBlank(field.valueSetCode())
                        && !valueSetItems.getOrDefault(field.valueSetCode(), Set.of()).contains(text)) {
                    return InterfaceDefService.fieldError(fieldCode, "VALUE_NOT_IN_SET",
                            "字段值不在值集 " + field.valueSetCode() + " 内：" + fieldCode + "=" + text);
                }
            }
            case "NUMBER" -> {
                if (!value.isIntegralNumber()) {
                    return InterfaceDefService.fieldError(fieldCode, "TYPE_INVALID",
                            "NUMBER 字段须为 JSON 整数：" + fieldCode);
                }
                BigInteger number = value.bigIntegerValue();
                if (field.length() != null && number.toString().length() > field.length()) {
                    return InterfaceDefService.fieldError(fieldCode, "LENGTH_EXCEEDED",
                            "NUMBER 字段位数超限（上限 " + field.length() + "）：" + fieldCode);
                }
            }
            case "DECIMAL" -> {
                // 金额红线 1：必须 JSON 字符串且可解析 BigDecimal，JSON number 视为浮点禁止
                if (!value.isTextual()) {
                    return InterfaceDefService.fieldError(fieldCode, "TYPE_INVALID",
                            "DECIMAL 字段须为 JSON 字符串（十进制），禁止浮点数字面量：" + fieldCode);
                }
                try {
                    BigDecimal decimal = new BigDecimal(value.textValue());
                    if (field.precision() != null && decimal.scale() > field.precision()) {
                        return InterfaceDefService.fieldError(fieldCode, "PRECISION_EXCEEDED",
                                "DECIMAL 字段小数位超精度（上限 " + field.precision() + "）：" + fieldCode);
                    }
                } catch (NumberFormatException e) {
                    return InterfaceDefService.fieldError(fieldCode, "TYPE_INVALID",
                            "DECIMAL 字段须为可解析的十进制字符串：" + fieldCode);
                }
            }
            case "DATE" -> {
                if (!value.isTextual()) {
                    return InterfaceDefService.fieldError(fieldCode, "TYPE_INVALID",
                            "DATE 字段须为 yyyy-MM-dd 字符串：" + fieldCode);
                }
                try {
                    LocalDate.parse(value.textValue());
                } catch (Exception e) {
                    return InterfaceDefService.fieldError(fieldCode, "TYPE_INVALID",
                            "DATE 字段须为 yyyy-MM-dd：" + fieldCode);
                }
            }
            case "BOOLEAN" -> {
                if (!value.isBoolean()) {
                    return InterfaceDefService.fieldError(fieldCode, "TYPE_INVALID",
                            "BOOLEAN 字段须为 JSON 布尔值：" + fieldCode);
                }
            }
            default -> {
                return InterfaceDefService.fieldError(fieldCode, "TYPE_INVALID",
                        "字段值类型未定义：" + fieldCode + ", fieldType=" + field.fieldType());
            }
        }
        return null;
    }

    /** 通过校验的字段写入规范化值（DECIMAL 保留原样十进制字符串，NUMBER 为整数） */
    private static void normalizeTypedValue(ObjectNode normalized, InterfaceFieldDef field, JsonNode value) {
        switch (field.fieldType()) {
            case "NUMBER" -> normalized.put(field.fieldCode(), value.bigIntegerValue());
            case "BOOLEAN" -> normalized.put(field.fieldCode(), value.booleanValue());
            default -> normalized.put(field.fieldCode(), value.textValue());
        }
    }

    /** 规范化值对象 → 字符串值映射（source_record_key 组合用；数值/布尔取文本形式） */
    private static Map<String, String> toValueMap(ObjectNode values) {
        Map<String, String> map = new LinkedHashMap<>();
        values.fields().forEachRemaining(e -> {
            JsonNode v = e.getValue();
            map.put(e.getKey(), v.isTextual() ? v.textValue() : v.asText());
        });
        return map;
    }

    /** biz_no：行 bizNo 字段值（字符串）优先，兜底业务唯一键组合值，保证可读定位 */
    private static String bizNoOf(JsonNode record, String sourceRecordKey) {
        JsonNode bizNoNode = record.get("bizNo");
        if (bizNoNode != null && bizNoNode.isTextual() && !InterfaceDefService.isBlank(bizNoNode.textValue())) {
            return bizNoNode.textValue();
        }
        return sourceRecordKey;
    }

    private IngestRequest newIngestRequest(String sourceSystem, String interfaceCode, String idempotencyKey,
                                           byte[] rawBody, String payloadHash, String status, String errorMessage,
                                           KafkaLocator kafkaLocator) {
        IngestRequest request = new IngestRequest();
        request.setSourceSystem(sourceSystem);
        request.setInterfaceCode(interfaceCode);
        request.setIdempotencyKey(idempotencyKey);
        request.setPayloadHash(payloadHash);
        request.setPayload(new String(rawBody, StandardCharsets.UTF_8));
        request.setStatus(status);
        request.setErrorMessage(errorMessage);
        // traceId 写入（P3-05）：TraceContext 当前链路标识（TraceIdFilter 生成或透传），空则 NULL
        request.setTraceId(TraceContext.currentTraceId());
        // Kafka 消费定位元数据（票据 10）：at-least-once 定位落接入事实；HTTPS 为 null 不写（V14 列注释语义）
        if (kafkaLocator != null) {
            request.setKafkaTopic(kafkaLocator.topic());
            request.setKafkaPartition(kafkaLocator.partition());
            request.setKafkaOffset(kafkaLocator.offset());
        }
        return request;
    }

    private String toJson(List<Map<String, Object>> errors) {
        try {
            return objectMapper.writeValueAsString(errors);
        } catch (Exception e) {
            return "错误明细序列化失败：" + e.getMessage();
        }
    }

    /**
     * 行内存验证结果（验证与落库解耦：请求终态先行落库，行落库需 batchId 生成失败行占位键）。
     * {@code sourceRecordKey} 为 null 表示验证失败行（无唯一键可组合）。
     */
    record PendingLine(int recordIndex, JsonNode record, List<Map<String, Object>> rowErrors,
                       ObjectNode normalized, String sourceRecordKey) {
    }

    /**
     * 字段级错误（InterfaceDefService.fieldError 三键）→ 记录归属的结构化明细：
     * 扩展 recordIndex（头错误 0、行错误 1 起）与 fieldPath（header.<fieldCode> /
     * records[i].<fieldCode>，数组下标与报文 0 起下标一致；请求级错误两者为空）。
     */
    static List<Map<String, Object>> wrapFieldErrors(List<Map<String, String>> fieldErrors,
                                                     int recordIndex, String pathPrefix) {
        List<Map<String, Object>> details = new ArrayList<>();
        for (Map<String, String> fieldError : fieldErrors) {
            String fieldCode = fieldError.getOrDefault("fieldCode", "");
            details.add(errorDetail(recordIndex,
                    fieldCode.isEmpty() ? pathPrefix : pathPrefix + "." + fieldCode,
                    fieldCode, fieldError.get("rule"), fieldError.get("message")));
        }
        return details;
    }

    /** 结构化错误明细项（fieldCode/rule/message 对齐 fieldError 并扩展 recordIndex/fieldPath；公开供契约测试构造） */
    public static Map<String, Object> errorDetail(Integer recordIndex, String fieldPath,
                                                  String fieldCode, String rule, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("fieldCode", fieldCode == null ? "" : fieldCode);
        error.put("rule", rule);
        error.put("message", message);
        error.put("recordIndex", recordIndex);
        error.put("fieldPath", fieldPath);
        return error;
    }

    /** 请求 error_message 摘要（拒绝/重复行数；全通过返回 null） */
    private static String buildSummary(int rejectedLines, int duplicatesInRequest, int duplicatesExisting) {
        List<String> parts = new ArrayList<>();
        if (rejectedLines > 0) {
            parts.add("验证拒绝 " + rejectedLines + " 行");
        }
        if (duplicatesInRequest + duplicatesExisting > 0) {
            parts.add("重复未入库 " + (duplicatesInRequest + duplicatesExisting) + " 行（请求内 "
                    + duplicatesInRequest + "、业务键已存在 " + duplicatesExisting + "）");
        }
        return parts.isEmpty() ? null : truncate(String.join("；", parts));
    }

    /** error_details JSONB 文本 → 结构化明细列表（空/NULL 返回 null，表示无明细；自产 JSON 解析失败即终止） */
    private List<Map<String, Object>> parseErrorDetails(String errorDetailsJson) {
        if (errorDetailsJson == null || errorDetailsJson.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(errorDetailsJson, new TypeReference<>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException("error_details 解析失败：" + e.getMessage(), e);
        }
    }

    /** error_message 列宽截断（VARCHAR(1024)） */
    private static String truncate(String message) {
        if (message == null || message.length() <= ERROR_MESSAGE_MAX) {
            return message;
        }
        return message.substring(0, ERROR_MESSAGE_MAX);
    }
}
