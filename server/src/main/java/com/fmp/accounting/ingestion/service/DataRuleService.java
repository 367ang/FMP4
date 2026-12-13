package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.api.DataRuleCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldResponse;
import com.fmp.accounting.ingestion.api.DataRuleFieldUpdateRequest;
import com.fmp.accounting.ingestion.api.DataRuleResponse;
import com.fmp.accounting.ingestion.api.DataRuleUpdateRequest;
import com.fmp.accounting.ingestion.domain.DataRule;
import com.fmp.accounting.ingestion.domain.DataRuleField;
import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import com.fmp.accounting.ingestion.infra.DataRuleFieldMapper;
import com.fmp.accounting.ingestion.infra.DataRuleMapper;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceFieldDefMapper;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.domain.MappingDef;
import com.fmp.accounting.rule.service.FilterFieldMetaReadService;
import com.fmp.accounting.rule.service.ReleaseSnapshotService;
import com.fmp.accounting.rule.service.RuleDependencySnapshotService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 数据规则用例（P3-06 头 CRUD + 字段传递行 CRUD，issue #10 验收项 1/2/3）。
 *
 * <p>管理员把接口绑定到目标表（目标类型以 {@code TargetSpecs} 注册为准），配置字段传递行：取值方式三值
 * SOURCE_FIELD/CONSTANT/MAPPING、金额符号（DECIMAL 目标可 '-1' 红冲取反）、
 * 字段级更新旗标与记录级插入/更新方式；绑定接口的记录级筛选门控
 * {@code filterGroupId} 为可调内容（发布新版本调整，概要设计 §5.2）。
 *
 * <p><b>绑定身份不可变</b>（issue #10 验收项 3）：{@code interfaceId} 与 {@code targetType}
 * 一经创建不可变——更新命令不含二者，且状态列由发布专用 CAS 变更；
 * 其他内容（名称/描述/筛选门控/更新方式）在 DRAFT 态可编辑，历史由发布快照保留。
 *
 * <p><b>相容性校验</b>（issue #10 验收项 2，422 + {@code details.errors} 完整明细）：
 * 目标字段须在 {@code filter_field_meta} 白名单（目标暴露字段，经 rule 模块
 * 只读服务 {@link FilterFieldMetaReadService} 读取，不直达 rule.infra）；SOURCE_FIELD
 * 来源字段须存在于绑定接口 {@code interface_field_def} 且类型相容；MAPPING 映射定义须
 * 存在且未停用；CONSTANT 须能按目标类型解析。保存行与发布前校验共用同一规则来源
 * （{@link #fieldRuleErrors} 静态规则 + 上下文校验），避免口径漂移。
 *
 * <p>状态复用 rule 模块 ConfigStatus 字符串值；仅 DRAFT 可编辑（FROZEN 已发布内容不可变，
 * 账务红线第 5 条）；头/行更新携带 {@code rowVersion} 乐观锁，冲突 409（概要设计 §10.1）。
 */
@Service
public class DataRuleService {

    /** 配置状态缺省值：创建一律 DRAFT，状态由发布/停用专用端点变更（账务红线第 5 条） */
    private static final String DEFAULT_STATUS = "DRAFT";

    // 目标业务类型值域由 {@link TargetSpecs} 注册为准（应用层校验：不加 DB CHECK，后续扩类型免迁移）

    /** 取值方式三值（V18 chk_data_rule_field_source_type） */
    private static final String SOURCE_TYPE_SOURCE_FIELD = "SOURCE_FIELD";
    private static final String SOURCE_TYPE_CONSTANT = "CONSTANT";
    private static final String SOURCE_TYPE_MAPPING = "MAPPING";

    /** 金额符号（V18 chk_data_rule_field_symbol）：DECIMAL 目标可 '-1'（红冲取反） */
    public static final String SYMBOL_POSITIVE = "+1";
    public static final String SYMBOL_NEGATIVE = "-1";

    /** 常数解析形态（账务红线第 1 条：金额/数值一律十进制字符串，禁浮点） */
    private static final Pattern DECIMAL_PATTERN = Pattern.compile("-?\\d+(\\.\\d+)?");
    private static final Pattern INTEGER_PATTERN = Pattern.compile("-?\\d+");

    private final DataRuleMapper dataRuleMapper;
    private final DataRuleFieldMapper dataRuleFieldMapper;
    private final InterfaceDefMapper interfaceDefMapper;
    private final InterfaceFieldDefMapper interfaceFieldDefMapper;
    private final FilterFieldMetaReadService filterFieldMetaReadService;
    private final RuleDependencySnapshotService ruleDependencySnapshotService;
    private final ReleaseSnapshotService releaseSnapshotService;

    public DataRuleService(DataRuleMapper dataRuleMapper,
                           DataRuleFieldMapper dataRuleFieldMapper,
                           InterfaceDefMapper interfaceDefMapper,
                           InterfaceFieldDefMapper interfaceFieldDefMapper,
                           FilterFieldMetaReadService filterFieldMetaReadService,
                           RuleDependencySnapshotService ruleDependencySnapshotService,
                           ReleaseSnapshotService releaseSnapshotService) {
        this.dataRuleMapper = dataRuleMapper;
        this.dataRuleFieldMapper = dataRuleFieldMapper;
        this.interfaceDefMapper = interfaceDefMapper;
        this.interfaceFieldDefMapper = interfaceFieldDefMapper;
        this.filterFieldMetaReadService = filterFieldMetaReadService;
        this.ruleDependencySnapshotService = ruleDependencySnapshotService;
        this.releaseSnapshotService = releaseSnapshotService;
    }

    // ===== 头 CRUD =====

    @Transactional(readOnly = true)
    public PageResponse<DataRuleResponse> page(String codeLike, String nameLike,
                                               String sortField, String sortOrder, PageRequest pageRequest) {
        long total = dataRuleMapper.count(codeLike, nameLike);
        var list = dataRuleMapper
                .selectPage(codeLike, nameLike, sortField, sortOrder,
                        pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(DataRuleService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    @Transactional(readOnly = true)
    public DataRuleResponse get(Long id) {
        return toResponse(requireRuleExists(id));
    }

    /**
     * 创建数据规则：一律 DRAFT（状态由发布/停用专用端点变更，账务红线第 5 条）；
     * 同一 {@code requestId} 重放返回首次创建结果（概要设计 §10.1，部分唯一索引兜底并发）；
     * {@code code} 全局唯一（先查后插，唯一索引兜底并发）；
     * 绑定接口须存在、目标类型须已注册目标结构（{@code TargetSpecs}）、筛选门控条件组须存在。
     */
    @Transactional
    public DataRuleResponse create(DataRuleCreateRequest request) {
        var existing = dataRuleMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            // 幂等重放：同一 requestId 返回首次创建结果
            return toResponse(existing.get());
        }
        if (!TargetSpecs.registered(request.targetType())) {
            throw BizException.unprocessable("ING_DATA_RULE_INVALID", "数据规则校验失败",
                    Map.of("errors", List.of(fieldError(null, "TARGET_TYPE_INVALID",
                            "targetType 未注册目标结构（TargetSpecs）：" + request.targetType()))));
        }
        requireInterfaceExists(request.interfaceId());
        List<Map<String, String>> errors = new ArrayList<>();
        if (request.filterGroupId() != null
                && !ruleDependencySnapshotService.filterGroupExists(request.filterGroupId())) {
            errors.add(fieldError(null, "FILTER_GROUP_NOT_FOUND",
                    "筛选门控条件组不存在：" + request.filterGroupId()));
        }
        if (!errors.isEmpty()) {
            throw BizException.unprocessable("ING_DATA_RULE_INVALID",
                    "数据规则校验失败", Map.of("errors", errors));
        }
        if (dataRuleMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("ING_DATA_RULE_CODE_DUPLICATED",
                    "数据规则编码已存在：" + request.code());
        }

        try {
            var dataRule = new DataRule(null, request.code(), request.name(),
                    blankToNull(request.description()), request.interfaceId(), request.targetType(),
                    request.filterGroupId(), Boolean.TRUE.equals(request.updateExisting()),
                    DEFAULT_STATUS, request.requestId(), null, null, null);
            dataRuleMapper.insert(dataRule);
            return toResponse(dataRuleMapper.selectByCode(request.code()).orElseThrow());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突，不再访问数据库
            throw BizException.conflict("ING_DATA_RULE_CODE_DUPLICATED",
                    "数据规则编码已存在：" + request.code());
        }
    }

    /**
     * 更新数据规则：仅 DRAFT 可编辑（FROZEN 已发布内容不可变，账务红线第 5 条）；
     * 乐观锁 {@code rowVersion} 条件更新（冲突 409）。
     *
     * <p>绑定身份不可变：更新命令不含 interfaceId/targetType（Controller 层结构上拒绝），
     * 筛选门控 {@code filterGroupId} 属可调内容（经发布新版本调整，issue #10 验收项 3）。
     */
    @Transactional
    public DataRuleResponse update(Long id, DataRuleUpdateRequest request) {
        var existing = requireRuleExists(id);
        requireDraftForUpdate(existing.status());
        if (!existing.code().equals(request.code())) {
            var byCode = dataRuleMapper.selectByCode(request.code());
            if (byCode.isPresent() && !byCode.get().id().equals(id)) {
                throw BizException.conflict("ING_DATA_RULE_CODE_DUPLICATED",
                        "数据规则编码已存在：" + request.code());
            }
        }
        List<Map<String, String>> errors = new ArrayList<>();
        if (request.filterGroupId() != null
                && !ruleDependencySnapshotService.filterGroupExists(request.filterGroupId())) {
            errors.add(fieldError(null, "FILTER_GROUP_NOT_FOUND",
                    "筛选门控条件组不存在：" + request.filterGroupId()));
        }
        // 记录级/字段级更新方式联动：关掉记录级更新时，已声明参与更新的字段行须先调整
        if (!Boolean.TRUE.equals(request.updateExisting()) && existing.updateExisting()) {
            boolean hasUpdateFlag = dataRuleFieldMapper.selectByRuleId(id).stream()
                    .anyMatch(DataRuleService::updateFlagOn);
            if (hasUpdateFlag) {
                errors.add(fieldError(null, "UPDATE_FLAG_CONFLICT",
                        "updateExisting 置为 false 前须先移除参与更新的字段行（update_flag=true）"));
            }
        }
        if (!errors.isEmpty()) {
            throw BizException.unprocessable("ING_DATA_RULE_INVALID",
                    "数据规则校验失败", Map.of("errors", errors));
        }

        var updated = new DataRule(id, request.code(), request.name(),
                blankToNull(request.description()), existing.interfaceId(), existing.targetType(),
                request.filterGroupId(), request.updateExisting(), existing.status(),
                existing.requestId(), request.rowVersion(), null, null);
        int rows = dataRuleMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("ING_DATA_RULE_VERSION_CONFLICT",
                    "数据规则已被其他操作更新，请刷新后重试");
        }
        return toResponse(requireRuleExists(id));
    }

    /**
     * 删除数据规则：先删字段行再删头。仅 DRAFT 可删除（账务红线第 5 条）；
     * 已有发布版本历史（rule_release 有快照）的规则不可删除——历史版本不可变快照保留，
     * 删除头会使快照失去归属（issue #10 验收项 3「被引用配置不可物理删除」）。
     */
    @Transactional
    public void delete(Long id) {
        var existing = requireRuleExists(id);
        requireDraft("删除", existing.status());
        if (!releaseSnapshotService
                .listSnapshots(DataRuleReleaseService.SNAPSHOT_CONFIG_TYPE, id).isEmpty()) {
            throw BizException.conflict("ING_DATA_RULE_HAS_VERSIONS",
                    "数据规则已有发布版本历史，不可删除（可停用后经解冻重新编辑）：id=" + id);
        }
        dataRuleFieldMapper.deleteByRuleId(id);
        dataRuleMapper.deleteById(id);
    }

    // ===== 字段行子资源 =====

    @Transactional(readOnly = true)
    public List<DataRuleFieldResponse> listFields(Long ruleId) {
        requireRuleExists(ruleId);
        return dataRuleFieldMapper.selectByRuleId(ruleId).stream()
                .map(DataRuleService::toFieldResponse)
                .toList();
    }

    /**
     * 新增字段行：目标字段同规则内唯一、SOURCE_FIELD 来源字段编码同规则内唯一
     * （数据库唯一/部分唯一索引兜底并发）；相容性与引用有效性 422 完整明细；
     * 父规则非 DRAFT（已发布内容不可变）时拒绝 409（账务红线第 5 条）。
     */
    @Transactional
    public DataRuleFieldResponse addField(Long ruleId, DataRuleFieldCreateRequest request) {
        var dataRule = requireRuleExists(ruleId);
        requireDraftForUpdate(dataRule.status());
        FieldPayload payload = payloadOf(request);
        validateField(dataRule, payload);

        if (dataRuleFieldMapper.selectByRuleIdAndTargetField(ruleId, payload.targetField()).isPresent()) {
            throw BizException.conflict("ING_DATA_RULE_FIELD_TARGET_DUPLICATED",
                    "目标字段已存在取值配置：" + payload.targetField());
        }
        if (SOURCE_TYPE_SOURCE_FIELD.equals(payload.sourceType())
                && dataRuleFieldMapper.selectByRuleIdAndSourceField(ruleId, payload.sourceFieldCode()).isPresent()) {
            throw BizException.conflict("ING_DATA_RULE_FIELD_SOURCE_DUPLICATED",
                    "来源字段已被其他目标字段使用：" + payload.sourceFieldCode());
        }

        try {
            var field = new DataRuleField(null, ruleId, payload.targetField(), payload.sourceType(),
                    payload.sourceFieldCode(), payload.constantValue(), payload.mappingDefId(),
                    payload.symbol(), payload.updateFlag(), payload.displayOrder(),
                    null, null, null);
            dataRuleFieldMapper.insert(field);
            return toFieldResponse(dataRuleFieldMapper
                    .selectByRuleIdAndTargetField(ruleId, payload.targetField()).orElseThrow());
        } catch (DuplicateKeyException e) {
            throw fieldDuplicateKeyConflict(payload, e);
        }
    }

    /**
     * 更新字段行：乐观锁 {@code rowVersion} 条件更新（冲突 409）；改目标字段/来源字段编码时
     * 校验未被占用。父规则非 DRAFT（已发布内容不可变）时拒绝 409（账务红线第 5 条）。
     */
    @Transactional
    public DataRuleFieldResponse updateField(Long ruleId, Long fieldId, DataRuleFieldUpdateRequest request) {
        var dataRule = requireRuleExists(ruleId);
        requireDraftForUpdate(dataRule.status());
        var existing = requireFieldExists(ruleId, fieldId);
        FieldPayload payload = payloadOf(request);
        validateField(dataRule, payload);

        if (!existing.targetField().equals(payload.targetField())
                && dataRuleFieldMapper.selectByRuleIdAndTargetField(ruleId, payload.targetField()).isPresent()) {
            throw BizException.conflict("ING_DATA_RULE_FIELD_TARGET_DUPLICATED",
                    "目标字段已存在取值配置：" + payload.targetField());
        }
        boolean sourceChanged = !SOURCE_TYPE_SOURCE_FIELD.equals(existing.sourceType())
                || !existing.sourceFieldCode().equals(payload.sourceFieldCode());
        if (SOURCE_TYPE_SOURCE_FIELD.equals(payload.sourceType()) && sourceChanged
                && dataRuleFieldMapper.selectByRuleIdAndSourceField(ruleId, payload.sourceFieldCode())
                        .filter(row -> !row.id().equals(fieldId)).isPresent()) {
            throw BizException.conflict("ING_DATA_RULE_FIELD_SOURCE_DUPLICATED",
                    "来源字段已被其他目标字段使用：" + payload.sourceFieldCode());
        }

        var updated = new DataRuleField(fieldId, ruleId, payload.targetField(), payload.sourceType(),
                payload.sourceFieldCode(), payload.constantValue(), payload.mappingDefId(),
                payload.symbol(), payload.updateFlag(), payload.displayOrder(),
                request.rowVersion(), null, null);
        int rows = dataRuleFieldMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("ING_DATA_RULE_FIELD_VERSION_CONFLICT",
                    "字段行已被其他操作更新，请刷新后重试");
        }
        return toFieldResponse(requireFieldExists(ruleId, fieldId));
    }

    @Transactional
    public void deleteField(Long ruleId, Long fieldId) {
        var dataRule = requireRuleExists(ruleId);
        requireDraftForUpdate(dataRule.status());
        requireFieldExists(ruleId, fieldId);
        dataRuleFieldMapper.deleteById(fieldId);
    }

    // ===== 校验规则（保存行与发布前校验共用，避免口径漂移） =====

    /**
     * 字段行完整校验：静态结构规则（{@link #fieldRuleErrors}）+ 上下文引用/相容性校验，
     * 汇总全部错误明细（targetField + 规则码 + 描述），
     * 由 {@link BizException#unprocessable} 携带进统一错误体 {@code details.errors}。
     */
    private void validateField(DataRule dataRule, FieldPayload payload) {
        List<Map<String, String>> errors = new ArrayList<>();
        errors.addAll(fieldRuleErrors(payload, targetMetaOf(payload.targetField()),
                sourceFieldOf(dataRule, payload)));
        errors.addAll(contextErrors(dataRule, payload));
        if (!errors.isEmpty()) {
            throw BizException.unprocessable("ING_DATA_RULE_FIELD_INVALID",
                    "数据规则字段行校验失败", Map.of("errors", errors));
        }
    }

    /**
     * 上下文引用/相容性校验（查库部分）：目标字段白名单、SOURCE_FIELD 来源存在与类型相容、
     * MAPPING 存在且未停用、字段级更新旗标与规则头联动。
     */
    List<Map<String, String>> contextErrors(DataRule dataRule, FieldPayload payload) {
        return contextErrors(dataRule, payload, targetMetaOf(payload.targetField()),
                sourceFieldOf(dataRule, payload));
    }

    private List<Map<String, String>> contextErrors(DataRule dataRule, FieldPayload payload,
                                                    FilterFieldMeta targetMeta,
                                                    InterfaceFieldDef sourceField) {
        List<Map<String, String>> errors = new ArrayList<>();

        // 目标字段须在 filter_field_meta 白名单（目标暴露字段，不手输列名）
        if (targetMeta == null) {
            errors.add(fieldError(payload.targetField(), "TARGET_FIELD_NOT_ALLOWED",
                    "目标字段不在 filter_field_meta 白名单（目标暴露字段）：" + payload.targetField()));
        }
        // 目标字段须在该目标类型业务可写面（TargetSpecs 注册；控制字段归执行层/P4 红冲域）
        TargetSpecs.TargetSpec spec = TargetSpecs.find(dataRule.targetType());
        if (spec != null && !spec.writableFieldTypes().containsKey(payload.targetField())) {
            errors.add(fieldError(payload.targetField(), "TARGET_FIELD_NOT_ALLOWED",
                    "目标字段不在该目标类型业务可写面（" + dataRule.targetType() + "）：" + payload.targetField()));
        }

        if (SOURCE_TYPE_SOURCE_FIELD.equals(payload.sourceType())) {
            // 来源字段须存在于绑定接口的字段定义（草稿即可，issue #10 验收项 2）
            if (sourceField == null) {
                errors.add(fieldError(payload.targetField(), "SOURCE_FIELD_NOT_FOUND",
                        "来源字段不存在于绑定接口的字段定义：" + payload.sourceFieldCode()));
            } else if (targetMeta != null
                    && !isTypeCompatible(sourceField.fieldType(), targetMeta.fieldType())) {
                errors.add(fieldError(payload.targetField(), "SOURCE_TARGET_TYPE_INCOMPATIBLE",
                        "来源/目标类型不相容：" + sourceField.fieldType() + " → " + targetMeta.fieldType()
                                + "（允许同型直传、NUMBER→DECIMAL、CHAR→DECIMAL、CHAR→DATE）"));
            }
        }

        if (SOURCE_TYPE_MAPPING.equals(payload.sourceType())) {
            var mappingDef = ruleDependencySnapshotService.findMappingDef(payload.mappingDefId());
            if (mappingDef.isEmpty()) {
                errors.add(fieldError(payload.targetField(), "MAPPING_NOT_FOUND",
                        "映射定义不存在：" + payload.mappingDefId()));
            } else if ("DISABLED".equals(mappingDef.get().status())) {
                errors.add(fieldError(payload.targetField(), "MAPPING_DISABLED",
                        "映射定义已停用，不可被新配置引用：" + mappingDef.get().code()));
            }
        }

        // 字段级更新旗标联动：仅记录级 update_existing=true 时字段可参与更新
        if (payload.updateFlag() && !Boolean.TRUE.equals(dataRule.updateExisting())) {
            errors.add(fieldError(payload.targetField(), "UPDATE_FLAG_NOT_ALLOWED",
                    "update_flag 仅在规则 update_existing=true 时可配置"));
        }

        return errors;
    }

    /**
     * 单字段行规则校验（静态部分，发布前校验复用）：
     * 取值方式联动缺失、金额符号适用范围、常数按目标类型解析、来源/目标类型相容，
     * 以及来源/目标长度/精度相容（V18 目标字段元数据：来源 CHAR length &gt; 目标 length →
     * LENGTH_EXCEEDED；来源 DECIMAL precision &gt; 目标 precision → PRECISION_EXCEEDED，
     * 依据 V14 目标列实际定义，防止执行期截断/精度丢失）。
     * 返回错误明细列表（空列表 = 通过）。
     *
     * @param targetMeta  目标字段元数据（不在白名单时为 null，类型/长度规则跳过并交给上下文校验报告）
     * @param sourceField 来源字段行（SOURCE_FIELD 且来源可确定时非空，否则跳过相容/长度检查）
     */
    static List<Map<String, String>> fieldRuleErrors(FieldPayload payload,
                                                     FilterFieldMeta targetMeta,
                                                     InterfaceFieldDef sourceField) {
        List<Map<String, String>> errors = new ArrayList<>();
        String targetFieldType = targetMeta == null ? null : targetMeta.fieldType();
        String sourceFieldType = sourceField == null ? null : sourceField.fieldType();

        // 取值方式联动缺失
        switch (payload.sourceType()) {
            case SOURCE_TYPE_SOURCE_FIELD -> {
                if (isBlank(payload.sourceFieldCode())) {
                    errors.add(fieldError(payload.targetField(), "SOURCE_FIELD_REQUIRED",
                            "取值方式 SOURCE_FIELD 需要来源字段 sourceFieldCode"));
                }
            }
            case SOURCE_TYPE_CONSTANT -> {
                if (payload.constantValue() == null || payload.constantValue().isBlank()) {
                    errors.add(fieldError(payload.targetField(), "CONSTANT_VALUE_REQUIRED",
                            "取值方式 CONSTANT 需要常数值 constantValue"));
                }
            }
            case SOURCE_TYPE_MAPPING -> {
                if (payload.mappingDefId() == null) {
                    errors.add(fieldError(payload.targetField(), "MAPPING_DEF_REQUIRED",
                            "取值方式 MAPPING 需要映射定义 mappingDefId"));
                }
            }
            default -> errors.add(fieldError(payload.targetField(), "SOURCE_TYPE_INVALID",
                    "sourceType 须为 SOURCE_FIELD/CONSTANT/MAPPING 之一：" + payload.sourceType()));
        }

        if (targetFieldType != null) {
            // 金额符号：'-1' 仅 DECIMAL 目标可配（红冲取反，账务红线第 6 条对向金额取相反数）
            if (SYMBOL_NEGATIVE.equals(payload.symbol()) && !"DECIMAL".equals(targetFieldType)) {
                errors.add(fieldError(payload.targetField(), "SYMBOL_NOT_ALLOWED",
                        "金额符号 -1 仅目标字段为 DECIMAL 类型可配置，当前：" + targetFieldType));
            }

            // CONSTANT 按目标类型解析（DECIMAL 十进制字符串 / DATE yyyy-MM-dd / BOOLEAN true/false）
            if (SOURCE_TYPE_CONSTANT.equals(payload.sourceType())
                    && !isBlank(payload.constantValue())
                    && !constantParsable(payload.constantValue(), targetFieldType)) {
                errors.add(fieldError(payload.targetField(), "CONSTANT_VALUE_UNPARSABLE",
                        "常数值无法按目标类型 " + targetFieldType + " 解析：" + payload.constantValue()
                                + "（DECIMAL 十进制字符串 / DATE yyyy-MM-dd / BOOLEAN true/false / NUMBER 整数）"));
            }

            // SOURCE_FIELD 类型相容（同型直传；NUMBER→DECIMAL；CHAR→DECIMAL；CHAR→DATE）
            if (SOURCE_TYPE_SOURCE_FIELD.equals(payload.sourceType())
                    && !isBlank(payload.sourceFieldCode())
                    && sourceFieldType != null
                    && !isTypeCompatible(sourceFieldType, targetFieldType)) {
                errors.add(fieldError(payload.targetField(), "SOURCE_TARGET_TYPE_INCOMPATIBLE",
                        "来源/目标类型不相容：" + sourceFieldType + " → " + targetFieldType
                                + "（允许同型直传、NUMBER→DECIMAL、CHAR→DECIMAL、CHAR→DATE）"));
            }

            // SOURCE_FIELD 长度相容：来源 CHAR 声明长度超出目标字段长度（V14 实际列定义），防执行期截断
            if (SOURCE_TYPE_SOURCE_FIELD.equals(payload.sourceType())
                    && sourceField != null
                    && "CHAR".equals(sourceFieldType)
                    && targetMeta.length() != null
                    && sourceField.length() != null
                    && sourceField.length() > targetMeta.length()) {
                errors.add(fieldError(payload.targetField(), "LENGTH_EXCEEDED",
                        "来源字段长度超出目标字段长度：" + payload.sourceFieldCode()
                                + "（" + sourceField.length() + " > " + targetMeta.length()
                                + "），执行期将截断"));
            }

            // SOURCE_FIELD 精度相容：来源 DECIMAL 小数位超出目标字段精度（V14 实际列定义），防精度丢失
            if (SOURCE_TYPE_SOURCE_FIELD.equals(payload.sourceType())
                    && sourceField != null
                    && "DECIMAL".equals(sourceFieldType)
                    && targetMeta.precision() != null
                    && sourceField.precision() != null
                    && sourceField.precision() > targetMeta.precision()) {
                errors.add(fieldError(payload.targetField(), "PRECISION_EXCEEDED",
                        "来源字段精度超出目标字段精度：" + payload.sourceFieldCode()
                                + "（" + sourceField.precision() + " > " + targetMeta.precision()
                                + "），执行期将丢失小数"));
            }
        }

        return errors;
    }

    /**
     * 来源/目标类型相容规则（issue #10 验收项 2）：
     * 同型直传；NUMBER→DECIMAL 允许（数值族无损直传，整数可放入 DECIMAL）；
     * CHAR→DECIMAL 允许（运行期按十进制字符串解析，防浮点，账务红线第 1 条）；
     * CHAR→DATE 允许（yyyy-MM-dd 运行期校验）；其余异型拒绝
     * （含 DECIMAL→NUMBER 可能丢小数、DATE/BOOLEAN 与其他类型互转语义不明）。
     */
    static boolean isTypeCompatible(String sourceType, String targetType) {
        if (sourceType.equals(targetType)) {
            return true;
        }
        return "NUMBER".equals(sourceType) && "DECIMAL".equals(targetType)
                || "CHAR".equals(sourceType) && "DECIMAL".equals(targetType)
                || "CHAR".equals(sourceType) && "DATE".equals(targetType);
    }

    /**
     * 常数值按目标类型解析检查（保存与发布校验同口径）：
     * CHAR 任意非空文本；NUMBER 整数、DECIMAL 十进制字符串（禁浮点/科学计数，账务红线第 1 条）；
     * DATE {@code yyyy-MM-dd}；BOOLEAN {@code true/false}。
     */
    static boolean constantParsable(String constantValue, String targetType) {
        return switch (targetType) {
            case "CHAR" -> true;
            case "NUMBER" -> INTEGER_PATTERN.matcher(constantValue).matches();
            case "DECIMAL" -> DECIMAL_PATTERN.matcher(constantValue).matches();
            case "DATE" -> parsableDate(constantValue);
            case "BOOLEAN" -> "true".equals(constantValue) || "false".equals(constantValue);
            default -> false;
        };
    }

    /** 错误明细结构（targetField + rule + message），发布前校验复用同一结构 */
    static Map<String, String> fieldError(String targetField, String rule, String message) {
        return Map.of("targetField", targetField == null ? "" : targetField,
                "rule", rule, "message", message);
    }

    /** 空白判定（发布前校验复用） */
    static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * 并发兜底：按违反的唯一索引转语义化冲突（事务已中止，不再访问数据库）。
     */
    private static BizException fieldDuplicateKeyConflict(FieldPayload payload, DuplicateKeyException e) {
        if (String.valueOf(e.getMessage()).contains("source_field_code")) {
            return BizException.conflict("ING_DATA_RULE_FIELD_SOURCE_DUPLICATED",
                    "来源字段已被其他目标字段使用：" + payload.sourceFieldCode());
        }
        return BizException.conflict("ING_DATA_RULE_FIELD_TARGET_DUPLICATED",
                "目标字段已存在取值配置：" + payload.targetField());
    }

    // ===== 私有辅助 =====

    private DataRule requireRuleExists(Long id) {
        return dataRuleMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("ING_DATA_RULE_NOT_FOUND",
                        "数据规则不存在：id=" + id));
    }

    private DataRuleField requireFieldExists(Long ruleId, Long fieldId) {
        var field = dataRuleFieldMapper.selectById(fieldId);
        if (field.isEmpty() || !field.get().dataRuleId().equals(ruleId)) {
            throw BizException.notFound("ING_DATA_RULE_FIELD_NOT_FOUND",
                    "字段行不存在：dataRuleId=" + ruleId + ", fieldId=" + fieldId);
        }
        return field.get();
    }

    private void requireInterfaceExists(Long interfaceId) {
        if (interfaceDefMapper.selectById(interfaceId).isEmpty()) {
            throw BizException.notFound("ING_INTERFACE_NOT_FOUND",
                    "绑定接口不存在：id=" + interfaceId);
        }
    }

    /** 仅 DRAFT 可编辑：已发布（FROZEN）或已停用内容不可变，一律 409（账务红线第 5 条） */
    private static void requireDraftForUpdate(String status) {
        requireDraft("更新", status);
    }

    /** 仅 DRAFT 可执行的动作（更新/删除）：已发布或已停用一律 409（账务红线第 5 条） */
    private static void requireDraft(String actionLabel, String status) {
        if (!DEFAULT_STATUS.equals(status)) {
            throw BizException.conflict("ING_DATA_RULE_FROZEN",
                    "数据规则仅 DRAFT 状态可" + actionLabel + "（已发布内容不可变），当前状态：" + status);
        }
    }

    /** 目标字段元数据（filter_field_meta 白名单；不在白名单时为 null） */
    private FilterFieldMeta targetMetaOf(String targetField) {
        return filterFieldMetaReadService.findByFieldName(targetField).orElse(null);
    }

    /** SOURCE_FIELD 来源字段行（绑定接口字段定义中存在时非空） */
    private InterfaceFieldDef sourceFieldOf(DataRule dataRule, FieldPayload payload) {
        if (!SOURCE_TYPE_SOURCE_FIELD.equals(payload.sourceType()) || isBlank(payload.sourceFieldCode())) {
            return null;
        }
        return interfaceFieldDefMapper
                .selectByInterfaceIdAndFieldCode(dataRule.interfaceId(), payload.sourceFieldCode())
                .orElse(null);
    }

    private static boolean updateFlagOn(DataRuleField field) {
        return Boolean.TRUE.equals(field.updateFlag());
    }

    private static boolean parsableDate(String value) {
        try {
            LocalDate.parse(value);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value;
    }

    /**
     * 字段行负载（创建/更新/发布前校验的公共字段归一：布尔缺省 false、符号/顺序缺省）。
     * 发布前校验（DataRuleReleaseService）以本类型复用单行校验规则，保证「草稿行保存」
     * 与「发布校验」口径单一。
     */
    record FieldPayload(String targetField,
                        String sourceType,
                        String sourceFieldCode,
                        String constantValue,
                        Long mappingDefId,
                        String symbol,
                        boolean updateFlag,
                        Integer displayOrder) {

        static FieldPayload of(String targetField, String sourceType, String sourceFieldCode,
                               String constantValue, Long mappingDefId, String symbol,
                               Boolean updateFlag, Integer displayOrder) {
            return new FieldPayload(targetField, sourceType, sourceFieldCode, constantValue, mappingDefId,
                    isBlank(symbol) ? SYMBOL_POSITIVE : symbol,
                    Boolean.TRUE.equals(updateFlag),
                    displayOrder == null ? 0 : displayOrder);
        }

        /** 由库中字段行构建（发布前校验/内容快照用） */
        static FieldPayload of(DataRuleField field) {
            return of(field.targetField(), field.sourceType(), field.sourceFieldCode(),
                    field.constantValue(), field.mappingDefId(), field.symbol(),
                    field.updateFlag(), field.displayOrder());
        }
    }

    private static FieldPayload payloadOf(DataRuleFieldCreateRequest request) {
        return FieldPayload.of(request.targetField(), request.sourceType(), request.sourceFieldCode(),
                request.constantValue(), request.mappingDefId(), request.symbol(),
                request.updateFlag(), request.displayOrder());
    }

    private static FieldPayload payloadOf(DataRuleFieldUpdateRequest request) {
        return FieldPayload.of(request.targetField(), request.sourceType(), request.sourceFieldCode(),
                request.constantValue(), request.mappingDefId(), request.symbol(),
                request.updateFlag(), request.displayOrder());
    }

    private static DataRuleResponse toResponse(DataRule dataRule) {
        return new DataRuleResponse(dataRule.id(), dataRule.code(), dataRule.name(),
                dataRule.description(), dataRule.interfaceId(), dataRule.targetType(),
                dataRule.filterGroupId(), dataRule.updateExisting(), dataRule.status(),
                dataRule.rowVersion(), dataRule.createdAt(), dataRule.updatedAt());
    }

    private static DataRuleFieldResponse toFieldResponse(DataRuleField field) {
        return new DataRuleFieldResponse(field.id(), field.dataRuleId(), field.targetField(),
                field.sourceType(), field.sourceFieldCode(), field.constantValue(),
                field.mappingDefId(), field.symbol(), field.updateFlag(), field.displayOrder(),
                field.rowVersion(), field.createdAt(), field.updatedAt());
    }
}
