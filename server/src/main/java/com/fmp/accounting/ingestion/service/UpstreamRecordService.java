package com.fmp.accounting.ingestion.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fmp.accounting.ingestion.api.IngestBatchResponse;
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
import com.fmp.accounting.shared.support.CanonicalJson;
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
 * 上游 HTTPS 接入接收用例（P3-08，概要设计 §10.2 端点契约 / §11.3 验证口径 / §8.2 请求幂等）。
 *
 * <p>接收流程（单个 {@code @Transactional} 事务，§8.3 终态一次落库）：
 * 接口状态检查（未发布/已停用拒收）→ 取当前发布版本（只依据 interface_version.content_json，
 * 禁止回查 interface_field_def 草稿表——账务红线第 4 条）→ 请求级幂等四态判定 →
 * 按发布版本验证（一次性完整错误明细）→ 验证失败落 REJECTED 留痕后 422（头/行不落，不创建半批次）；
 * 验证通过落 ingest_request(VALIDATED) + interface_header + interface_line（不写目标层，
 * 目标同步归数据规则票）。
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
 * <p>行级业务重复：行落库 {@code insertOnConflictDoNothing}（uk_interface_line_source 兜底），
 * 冲突行不覆盖已有数据（概要 §10.2），该行在响应中记 DUPLICATE、摘要写入请求 error_message，
 * 其余行正常 VALIDATED，请求整体仍 202（与 Kafka 链「重复投递不重复入库」同口径）。
 *
 * <p>红线：payload_hash 为请求体原始字节 SHA-256（字节级同报文判定，不做 JSON 规范化）；
 * DECIMAL 字段必须是 JSON 字符串且可解析 BigDecimal，收到 JSON number 报错（禁止浮点）；
 * 密钥与签名值不落任何日志（红线 10）。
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
     * 接收结果：accepted=false 表示验证失败（errors 完整明细，Controller 转 422，
     * 此时事务已正常提交 REJECTED 留痕——catch-rethrow 会回滚留痕行，故用结果对象回传）。
     * replayed=true 表示幂等重放（返回首次结果，records 行级摘要不再重建）。
     */
    public record ReceiveOutcome(
            boolean accepted,
            boolean replayed,
            Long batchId,
            String interfaceCode,
            String sourceSystem,
            String status,
            Integer recordCount,
            List<LineResult> records,
            String errorMessage,
            List<Map<String, String>> errors) {
    }

    /**
     * 行级接收结果：VALIDATED 已入库 / DUPLICATE 业务级重复未入库。
     */
    public record LineResult(
            Integer lineNo,
            String bizNo,
            String sourceRecordKey,
            String status,
            String message) {
    }

    /**
     * 接收一次上游投递（POST /api/v1/ingestion/{interfaceCode}/records）。
     *
     * @param interfaceCode  路径中的接口编码
     * @param idempotencyKey 请求头 Idempotency-Key（Controller 已拦缺失）
     * @param rawBody        请求体原始字节（payload_hash 与 JSONB 报文均以此为准）
     */
    @Transactional
    public ReceiveOutcome receive(String interfaceCode, String idempotencyKey, byte[] rawBody) {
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
        List<InterfaceFieldDef> fields = parsePublishedFields(versions.get(0).contentJson());

        // 5) 请求级幂等四态判定（payload_hash = 原始字节 SHA-256）
        String payloadHash = CanonicalJson.sha256Hex(rawBody);
        IngestRequest existing = requestMapper.findByIdempotencyKey(sourceSystem, interfaceCode, idempotencyKey);
        if (existing != null) {
            return resolveIdempotent(existing, payloadHash);
        }

        // 6) 按发布版本验证（§11.3 一次性返回完整不符合项；头信息同口径）
        JsonNode headerNode = root.get("header");
        JsonNode recordsNode = root.get("records");
        Map<String, Set<String>> valueSetItems = loadValueSetItems(fields);
        List<Map<String, String>> errors = new ArrayList<>();
        List<ObjectNode> recordValues = new ArrayList<>();
        var headerValidation = validateAndNormalize("HEADER",
                headerNode == null || headerNode.isNull() ? objectMapper.createObjectNode() : headerNode,
                fields, valueSetItems);
        errors.addAll(headerValidation.errors());
        if (recordsNode == null || !recordsNode.isArray() || recordsNode.isEmpty()) {
            errors.add(InterfaceDefService.fieldError("", "RECORDS_REQUIRED", "records 须为非空数组"));
        } else {
            for (int i = 0; i < recordsNode.size(); i++) {
                JsonNode record = recordsNode.get(i);
                if (!record.isObject()) {
                    errors.add(InterfaceDefService.fieldError("", "RECORD_INVALID",
                            "records[" + i + "] 须为 JSON 对象"));
                    continue;
                }
                var validation = validateAndNormalize("LINE", record, fields, valueSetItems);
                errors.addAll(validation.errors());
                recordValues.add(validation.normalized());
            }
        }

        if (!errors.isEmpty()) {
            // 7a) 验证失败：请求落 REJECTED + error_message（payload 照存供排查），头/行不落（不创建半批次）；
            //     事务正常提交后由 Controller 转 422（统一错误体 details.errors）
            IngestRequest request = newIngestRequest(sourceSystem, interfaceCode, idempotencyKey,
                    rawBody, payloadHash, STATUS_REJECTED, truncate(toJson(errors)));
            if (requestMapper.insertOnConflictDoNothing(request) == 0) {
                // 并发同键且双方均验证失败：按同报文重放返回首次结果
                IngestRequest first = requestMapper.findByIdempotencyKey(sourceSystem, interfaceCode, idempotencyKey);
                if (first == null) {
                    throw new IllegalStateException("请求级幂等插入失败且重查不可见：" + idempotencyKey);
                }
                return resolveIdempotent(first, payloadHash);
            }
            log.info("上游接收校验失败落 REJECTED, interfaceCode={}, batchId={}, 错误数={}",
                    interfaceCode, request.getId(), errors.size());
            return new ReceiveOutcome(false, false, request.getId(), interfaceCode, sourceSystem,
                    STATUS_REJECTED, 0, null, request.getErrorMessage(), errors);
        }

        // 7b) 验证通过：请求(VALIDATED) → 头 → 行，同事务终态直写（§8.3）；不写目标层（归数据规则票）
        IngestRequest request = newIngestRequest(sourceSystem, interfaceCode, idempotencyKey,
                rawBody, payloadHash, STATUS_VALIDATED, null);
        if (requestMapper.insertOnConflictDoNothing(request) == 0) {
            // 并发同键兜底（部分唯一索引）：插入 0 行 = 重查后按同哈希重放 / 异哈希 409
            IngestRequest first = requestMapper.findByIdempotencyKey(sourceSystem, interfaceCode, idempotencyKey);
            if (first == null) {
                throw new IllegalStateException("请求级幂等插入失败且重查不可见：" + idempotencyKey);
            }
            return resolveIdempotent(first, payloadHash);
        }

        InterfaceHeader header = new InterfaceHeader();
        header.setRequestId(request.getId());
        header.setInterfaceCode(interfaceCode);
        header.setSourceSystem(sourceSystem);
        header.setHeaderValues(headerValidation.normalized().toString());
        header.setStatus(STATUS_VALIDATED);
        headerMapper.insert(header);

        List<LineResult> lineResults = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        // errors 为空保证 records 全部为对象且验证通过，recordValues 与之按序对齐
        int lineNo = 0;
        for (JsonNode record : recordsNode) {
            lineNo++;
            String lineValuesJson = recordValues.get(lineNo - 1).toString();
            Map<String, String> valueMap = toValueMap(recordValues.get(lineNo - 1));
            String sourceRecordKey = SourceRecordKeyBuilder.build(fields, valueMap);

            InterfaceLine line = new InterfaceLine();
            line.setHeaderId(header.getId());
            line.setInterfaceCode(interfaceCode);
            line.setLineNo(lineNo);
            line.setBizNo(bizNoOf(record, sourceRecordKey));
            line.setSourceRecordKey(sourceRecordKey);
            line.setLinePayload(record.toString());
            line.setLineValues(lineValuesJson);
            line.setStatus(STATUS_VALIDATED);
            if (lineMapper.insertOnConflictDoNothing(line) == 1) {
                lineResults.add(new LineResult(lineNo, line.getBizNo(), sourceRecordKey, STATUS_VALIDATED, null));
            } else {
                // 业务级重复：不覆盖已有数据（概要 §10.2），本行记 DUPLICATE，其余行不受影响
                duplicates.add(sourceRecordKey);
                lineResults.add(new LineResult(lineNo, line.getBizNo(), sourceRecordKey, LINE_DUPLICATE,
                        "业务唯一键已存在，本行未重复入库"));
            }
        }

        String errorMessage = null;
        if (!duplicates.isEmpty()) {
            errorMessage = truncate("业务级重复未入库 " + duplicates.size() + " 行: "
                    + String.join(", ", duplicates));
            requestMapper.updateErrorMessage(request.getId(), errorMessage);
        }
        log.info("上游接收落库成功, interfaceCode={}, batchId={}, 行数={}, 重复行={}",
                interfaceCode, request.getId(), lineResults.size(), duplicates.size());
        return new ReceiveOutcome(true, false, request.getId(), interfaceCode, sourceSystem,
                STATUS_VALIDATED, lineResults.size(), lineResults, errorMessage, null);
    }

    /**
     * 批次查询（GET /api/v1/ingestion/batches/{batchId}）：请求状态 + 行级状态。
     * 验证失败的批次不落头/行（不创建半批次），行列表为空、错误明细由 error_message 承载。
     */
    @Transactional(readOnly = true)
    public IngestBatchResponse batch(Long batchId) {
        IngestRequest request = requestMapper.findById(batchId);
        if (request == null) {
            throw BizException.notFound("ING_BATCH_NOT_FOUND", "接收批次不存在：batchId=" + batchId);
        }
        List<IngestBatchResponse.LineStatus> lines = lineMapper.selectByRequestId(batchId).stream()
                .map(line -> new IngestBatchResponse.LineStatus(line.getId(), line.getLineNo(),
                        line.getBizNo(), line.getSourceRecordKey(), line.getStatus(), line.getErrorMessage()))
                .toList();
        return new IngestBatchResponse(request.getId(), request.getInterfaceCode(),
                request.getSourceSystem(), request.getStatus(), request.getErrorMessage(),
                request.getReceivedAt(), lines);
    }

    // ===== 幂等与私有辅助 =====

    /** 幂等命中判定：同键同哈希返回首次结果（重放）；同键异哈希 409（数据库唯一约束兜底防覆盖） */
    private ReceiveOutcome resolveIdempotent(IngestRequest existing, String payloadHash) {
        if (!existing.getPayloadHash().equals(payloadHash)) {
            throw BizException.conflict("ING_REQUEST_PAYLOAD_CONFLICT",
                    "同一幂等键已绑定不同报文，拒绝覆盖：batchId=" + existing.getId());
        }
        // 行级摘要不再重建（首次响应已返回）；recordCount 取库中落库行数
        return new ReceiveOutcome(true, true, existing.getId(), existing.getInterfaceCode(),
                existing.getSourceSystem(), existing.getStatus(),
                lineMapper.selectByRequestId(existing.getId()).size(), null,
                existing.getErrorMessage(), null);
    }

    /** 发布版本 content_json 的 fields[] 反序列化为轻量字段定义（结构见 InterfaceDefService.fieldContent） */
    private List<InterfaceFieldDef> parsePublishedFields(String contentJson) {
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

    /** 发布版本引用的全部值集项（valueSetCode → 有效值项编码集），枚举校验一次加载 */
    private Map<String, Set<String>> loadValueSetItems(List<InterfaceFieldDef> fields) {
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
                                           byte[] rawBody, String payloadHash, String status, String errorMessage) {
        IngestRequest request = new IngestRequest();
        request.setSourceSystem(sourceSystem);
        request.setInterfaceCode(interfaceCode);
        request.setIdempotencyKey(idempotencyKey);
        request.setPayloadHash(payloadHash);
        request.setPayload(new String(rawBody, StandardCharsets.UTF_8));
        request.setStatus(status);
        request.setErrorMessage(errorMessage);
        return request;
    }

    private String toJson(List<Map<String, String>> errors) {
        try {
            return objectMapper.writeValueAsString(errors);
        } catch (Exception e) {
            return "错误明细序列化失败：" + e.getMessage();
        }
    }

    private static String truncate(String message) {
        if (message == null || message.length() <= ERROR_MESSAGE_MAX) {
            return message;
        }
        return message.substring(0, ERROR_MESSAGE_MAX);
    }
}
