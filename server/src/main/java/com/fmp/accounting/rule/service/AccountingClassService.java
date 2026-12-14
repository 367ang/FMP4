package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.api.VoucherTemplateFieldResponse;
import com.fmp.accounting.masterdata.service.ValueSetReadService;
import com.fmp.accounting.masterdata.service.VoucherTemplateService;
import com.fmp.accounting.rule.api.AccountingClassCreateRequest;
import com.fmp.accounting.rule.api.AccountingClassResponse;
import com.fmp.accounting.rule.api.AccountingRuleFieldRequest;
import com.fmp.accounting.rule.api.AccountingRuleFieldResponse;
import com.fmp.accounting.rule.api.AccountingRuleRequest;
import com.fmp.accounting.rule.api.AccountingRuleResponse;
import com.fmp.accounting.rule.api.ClassPreviewRequest;
import com.fmp.accounting.rule.api.ClassPreviewResponse;
import com.fmp.accounting.rule.api.EventClassPreviewRequest;
import com.fmp.accounting.rule.api.EventClassPreviewResponse;
import com.fmp.accounting.rule.domain.AccountingClass;
import com.fmp.accounting.rule.domain.AccountingEvent;
import com.fmp.accounting.rule.domain.AccountingRule;
import com.fmp.accounting.rule.domain.AccountingRuleField;
import com.fmp.accounting.rule.domain.EventSource;
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterEvaluator;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.domain.SubEvent;
import com.fmp.accounting.rule.infra.AccountingClassMapper;
import com.fmp.accounting.rule.infra.AccountingEventMapper;
import com.fmp.accounting.rule.infra.AccountingRuleFieldMapper;
import com.fmp.accounting.rule.infra.AccountingRuleMapper;
import com.fmp.accounting.rule.infra.EventSourceMapper;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterFieldMetaMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
import com.fmp.accounting.rule.infra.MappingDefMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.rule.infra.SubEventMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 会计分类与分录规则用例（P4-03BE）：场景分类 CRUD/复制/停用/删除 + 分录规则与取值行 +
 * 冻结前校验（必输覆盖/映射引用）+ 样本预览（命中分类/分录与错误，不写正式账）。
 *
 * <p>分类=「子事件 × 凭证表 × 场景筛选条件」记账分流单元：条件经既有 {@link FilterEvaluator}
 * 结构化 AST 解释（不另写条件解释器）；同一子事件的分类条件须能确定唯一分类——零命中/多命中
 * 在执行/预览时记失败，不任意取第一条（概要设计 §5.3）。规则=分类下的一行分录；取值行=
 * 凭证表字段 × 取值段（SOURCE_FIELD/MAPPING/CONSTANT + 符号 + 拼接顺序）。
 *
 * <p>绑定身份：accountingEventId 一经创建不可变；subEventId/voucherTemplateId 保存后不可更改
 * （BR-C3）。冲销事件（reverseBaseOriginal=TRUE）不允许配置分类与分录规则（后端约束，
 * 逆向账务凭三属性执行复制取反，ADR-0006）。分类/规则无独立 FROZEN——事件级冻结产品抓手
 * （概要设计 §5.2）：事件冻结时全部非停用分类连同比录取值内联进 rule_release（见
 * {@link AccountingEventService}），本模块 status 仅 DRAFT/DISABLED（停用后不被内联）。
 *
 * <p>复制：分类与规则复制（名称=原名称+"_复制"，PRD §6.4，复制后默认可修改状态）；
 * 停用：CAS DRAFT→DISABLED（restore 反向）；删除：分类级联删规则与取值行（聚合根语义）；
 * 被引用约束——凭证表/值集属 masterdata（跨模块删除语义不耦合，V10/V18 先例）。
 */
@Service
public class AccountingClassService {

    /** 无登录上下文时的操作人缺省值 */
    private static final String DEFAULT_OPERATOR = "system";

    /** 复制后缀（PRD §6.4：名称=原名称+"_复制"） */
    private static final String COPY_SUFFIX = "_复制";

    private final AccountingClassMapper classMapper;
    private final AccountingRuleMapper ruleMapper;
    private final AccountingRuleFieldMapper ruleFieldMapper;
    private final AccountingEventMapper accountingEventMapper;
    private final SubEventMapper subEventMapper;
    private final EventSourceMapper eventSourceMapper;
    private final FilterGroupMapper filterGroupMapper;
    private final FilterConditionMapper filterConditionMapper;
    private final FilterFieldMetaMapper filterFieldMetaMapper;
    private final MappingDefMapper mappingDefMapper;
    private final MappingItemMapper mappingItemMapper;
    private final ValueSetReadService valueSetReadService;
    private final VoucherTemplateService voucherTemplateService;
    private final EventSourceSqlService eventSourceSqlService;

    public AccountingClassService(AccountingClassMapper classMapper,
                                  AccountingRuleMapper ruleMapper,
                                  AccountingRuleFieldMapper ruleFieldMapper,
                                  AccountingEventMapper accountingEventMapper,
                                  SubEventMapper subEventMapper,
                                  EventSourceMapper eventSourceMapper,
                                  FilterGroupMapper filterGroupMapper,
                                  FilterConditionMapper filterConditionMapper,
                                  FilterFieldMetaMapper filterFieldMetaMapper,
                                  MappingDefMapper mappingDefMapper,
                                  MappingItemMapper mappingItemMapper,
                                  ValueSetReadService valueSetReadService,
                                  VoucherTemplateService voucherTemplateService,
                                  EventSourceSqlService eventSourceSqlService) {
        this.classMapper = classMapper;
        this.ruleMapper = ruleMapper;
        this.ruleFieldMapper = ruleFieldMapper;
        this.accountingEventMapper = accountingEventMapper;
        this.subEventMapper = subEventMapper;
        this.eventSourceMapper = eventSourceMapper;
        this.filterGroupMapper = filterGroupMapper;
        this.filterConditionMapper = filterConditionMapper;
        this.filterFieldMetaMapper = filterFieldMetaMapper;
        this.mappingDefMapper = mappingDefMapper;
        this.mappingItemMapper = mappingItemMapper;
        this.valueSetReadService = valueSetReadService;
        this.voucherTemplateService = voucherTemplateService;
        this.eventSourceSqlService = eventSourceSqlService;
    }

    // ===== 分类查询 =====

    @Transactional(readOnly = true)
    public PageResponse<AccountingClassResponse> page(String codeLike, String nameLike,
                                                      String sortField, String sortOrder, PageRequest pageRequest) {
        long total = classMapper.count(codeLike, nameLike);
        var list = classMapper
                .selectPage(codeLike, nameLike, sortField, sortOrder,
                        pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(AccountingClassService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    @Transactional(readOnly = true)
    public AccountingClassResponse get(Long id) {
        return toResponse(requireClass(id));
    }

    /** 按分类查询规则列表（display_order、主键升序）——分类详情/前端规则列表用 */
    @Transactional(readOnly = true)
    public List<AccountingRuleResponse> getClassRules(Long classId) {
        requireClass(classId);
        return ruleMapper.selectByClassId(classId).stream()
                .map(AccountingClassService::toRuleResponse)
                .toList();
    }

    /** 按规则查询取值行列表（concat_order、主键升序）——前端分类编辑抽屉加载用（P4-03FE 契约补充） */
    @Transactional(readOnly = true)
    public List<AccountingRuleFieldResponse> getRuleFields(Long classId, Long ruleId) {
        requireClass(classId);
        requireRule(classId, ruleId);
        return ruleFieldMapper.selectByRuleId(ruleId).stream()
                .map(AccountingClassService::toFieldResponse)
                .toList();
    }

    // ===== 分类创建 =====

    /**
     * 创建会计分类：requestId 幂等重放；code 全局唯一；事件存在且非冲销事件（冲销事件
     * 不配置分类与分录规则，后端约束）；子事件/凭证表存在且子事件属于该事件；
     * 筛选组存在（可空）；绑定身份一经创建不可变。
     */
    @Transactional
    public AccountingClassResponse create(AccountingClassCreateRequest request) {
        var existing = classMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            return toResponse(existing.get());
        }
        if (classMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("RULE_ACCOUNTING_CLASS_CODE_DUPLICATED",
                    "会计分类编码已存在：" + request.code());
        }
        AccountingEvent event = requireEvent(request.accountingEventId());
        if (Boolean.TRUE.equals(event.reverseBaseOriginal())) {
            throw BizException.badRequest("RULE_ACCOUNTING_CLASS_REVERSE_EVENT_NOT_ALLOWED",
                    "冲销事件不配置分类与分录规则（逆向账务凭三属性执行复制取反）：eventId=" + event.id());
        }
        SubEvent subEvent = requireSubEvent(request.subEventId());
        if (!event.id().equals(subEvent.accountingEventId())) {
            throw BizException.badRequest("RULE_ACCOUNTING_CLASS_SUB_EVENT_MISMATCH",
                    "子事件不属于该会计事件：subEventId=" + subEvent.id()
                            + ", eventId=" + event.id());
        }
        requireVoucherTemplate(request.voucherTemplateId());
        if (request.filterGroupId() != null
                && !filterGroupMapper.selectById(request.filterGroupId()).isPresent()) {
            throw BizException.badRequest("RULE_ACCOUNTING_CLASS_FILTER_GROUP_NOT_FOUND",
                    "筛选组不存在：filterGroupId=" + request.filterGroupId());
        }
        try {
            classMapper.insert(new AccountingClass(null, request.code(), request.name(),
                    request.description(), request.accountingEventId(), request.subEventId(),
                    request.voucherTemplateId(), request.filterGroupId(),
                    request.effectiveFrom(), request.effectiveTo(), AccountingClass.STATUS_DRAFT,
                    request.requestId(), null, null, null));
        } catch (DuplicateKeyException e) {
            throw BizException.conflict("RULE_ACCOUNTING_CLASS_CODE_DUPLICATED",
                    "会计分类编码已存在：" + request.code());
        }
        return toResponse(classMapper.selectByCode(request.code()).orElseThrow());
    }

    /**
     * 更新会计分类：name/description/filterGroupId/有效期可改；绑定身份（事件/子事件/凭证表）
     * 保存后不可更改（BR-C3）；乐观锁 rowVersion（冲突 409）；停用状态不可编辑。
     */
    @Transactional
    public AccountingClassResponse update(Long id, com.fmp.accounting.rule.api.AccountingClassUpdateRequest request) {
        var existing = requireClass(id);
        if (AccountingClass.STATUS_DISABLED.equals(existing.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_CLASS_DISABLED",
                    "会计分类已停用，请先恢复：id=" + id);
        }
        if (request.filterGroupId() != null
                && !filterGroupMapper.selectById(request.filterGroupId()).isPresent()) {
            throw BizException.badRequest("RULE_ACCOUNTING_CLASS_FILTER_GROUP_NOT_FOUND",
                    "筛选组不存在：filterGroupId=" + request.filterGroupId());
        }
        int rows = classMapper.update(new AccountingClass(existing.id(), existing.code(),
                request.name(), request.description(), existing.accountingEventId(),
                existing.subEventId(), existing.voucherTemplateId(), request.filterGroupId(),
                request.effectiveFrom(), request.effectiveTo(), existing.status(),
                existing.requestId(), existing.rowVersion(), existing.createdAt(), existing.updatedAt()));
        if (rows == 0) {
            throw BizException.conflict("RULE_ACCOUNTING_CLASS_VERSION_CONFLICT",
                    "会计分类已被其他操作更新，请刷新后重试");
        }
        return toResponse(classMapper.selectById(id).orElseThrow());
    }

    /**
     * 停用/恢复：CAS DRAFT→DISABLED（restore 反向）；停用后不被事件级快照内联。
     */
    @Transactional
    public void setStatus(Long id, boolean disable) {
        var existing = requireClass(id);
        String from = disable ? AccountingClass.STATUS_DRAFT : AccountingClass.STATUS_DISABLED;
        String to = disable ? AccountingClass.STATUS_DISABLED : AccountingClass.STATUS_DRAFT;
        if (!from.equals(existing.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_CLASS_STATUS_CONFLICT",
                    "会计分类状态不允许该操作：id=" + id + ", status=" + existing.status());
        }
        int rows = classMapper.updateStatus(id, existing.rowVersion(), from, to);
        if (rows == 0) {
            throw BizException.conflict("RULE_ACCOUNTING_CLASS_VERSION_CONFLICT",
                    "会计分类已被其他操作更新，请刷新后重试");
        }
    }

    /**
     * 复制分类：名称=原名称+"_复制"（PRD §6.4），编码=原编码+"_COPY"+随机；子事件/凭证表绑定
     * 原样保留；规则与取值行全复制，复制后默认可修改状态（DRAFT）。
     */
    @Transactional
    public AccountingClassResponse copy(Long id) {
        var source = requireClass(id);
        String newCode = source.code() + "_COPY" + UUID.randomUUID().toString().replace("-", "")
                .substring(0, 6).toUpperCase();
        try {
            classMapper.insert(new AccountingClass(null, newCode, source.name() + COPY_SUFFIX,
                    source.description(), source.accountingEventId(), source.subEventId(),
                    source.voucherTemplateId(), source.filterGroupId(),
                    source.effectiveFrom(), source.effectiveTo(), AccountingClass.STATUS_DRAFT,
                    "copy-" + UUID.randomUUID(), null, null, null));
        } catch (DuplicateKeyException e) {
            throw BizException.conflict("RULE_ACCOUNTING_CLASS_CODE_DUPLICATED",
                    "会计分类编码已存在：" + newCode);
        }
        AccountingClass copied = classMapper.selectByCode(newCode).orElseThrow();
        for (AccountingRule rule : ruleMapper.selectByClassId(id)) {
            String newRuleCode = rule.code() + "_C" + UUID.randomUUID().toString().replace("-", "")
                    .substring(0, 6).toUpperCase();
            ruleMapper.insert(new AccountingRule(null, copied.id(), newRuleCode,
                    rule.name() + COPY_SUFFIX, rule.description(), rule.filterGroupId(),
                    rule.displayOrder(), rule.effectiveFrom(), rule.effectiveTo(),
                    AccountingRule.STATUS_DRAFT, "copy-" + UUID.randomUUID(), null, null, null));
            AccountingRule copiedRule = ruleMapper.selectByClassIdAndCode(copied.id(), newRuleCode).orElseThrow();
            for (AccountingRuleField field : ruleFieldMapper.selectByRuleId(rule.id())) {
                ruleFieldMapper.insert(new AccountingRuleField(null, copiedRule.id(),
                        field.voucherFieldCode(), field.valueMethod(), field.sourceField(),
                        field.mappingDefId(), field.constantValue(), field.symbol(),
                        field.concatOrder(), null, null, null));
            }
        }
        return toResponse(copied);
    }

    /**
     * 删除分类：级联删规则与取值行（聚合根语义）；停用状态亦可删（历史快照自包含不受影响）。
     */
    @Transactional
    public void delete(Long id) {
        requireClass(id);
        for (AccountingRule rule : ruleMapper.selectByClassId(id)) {
            ruleFieldMapper.deleteByRuleId(rule.id());
        }
        ruleMapper.deleteByClassId(id);
        classMapper.deleteById(id);
    }

    // ===== 规则（一行分录） =====

    /**
     * 新增规则：分类存在且非停用；编码分类内唯一；筛选组存在（可空）。
     */
    @Transactional
    public AccountingRuleResponse addRule(Long classId, AccountingRuleRequest request) {
        var accountingClass = requireClass(classId);
        requireEditable(accountingClass);
        if (request.filterGroupId() != null
                && !filterGroupMapper.selectById(request.filterGroupId()).isPresent()) {
            throw BizException.badRequest("RULE_ACCOUNTING_CLASS_FILTER_GROUP_NOT_FOUND",
                    "筛选组不存在：filterGroupId=" + request.filterGroupId());
        }
        try {
            ruleMapper.insert(new AccountingRule(null, classId, request.code(), request.name(),
                    request.description(), request.filterGroupId(), request.displayOrder(),
                    request.effectiveFrom(), request.effectiveTo(), AccountingRule.STATUS_DRAFT,
                    request.requestId(), null, null, null));
        } catch (DuplicateKeyException e) {
            throw BizException.conflict("RULE_ACCOUNTING_RULE_CODE_DUPLICATED",
                    "规则编码在分类内已存在：" + request.code());
        }
        return toRuleResponse(ruleMapper.selectByClassIdAndCode(classId, request.code()).orElseThrow());
    }

    /** 更新规则：乐观锁 rowVersion（冲突 409）。 */
    @Transactional
    public AccountingRuleResponse updateRule(Long classId, Long ruleId, AccountingRuleRequest request) {
        var accountingClass = requireClass(classId);
        requireEditable(accountingClass);
        AccountingRule existing = requireRule(classId, ruleId);
        if (request.filterGroupId() != null
                && !filterGroupMapper.selectById(request.filterGroupId()).isPresent()) {
            throw BizException.badRequest("RULE_ACCOUNTING_CLASS_FILTER_GROUP_NOT_FOUND",
                    "筛选组不存在：filterGroupId=" + request.filterGroupId());
        }
        int rows = ruleMapper.update(new AccountingRule(existing.id(), classId, existing.code(),
                request.name(), request.description(), request.filterGroupId(), request.displayOrder(),
                request.effectiveFrom(), request.effectiveTo(), existing.status(),
                existing.requestId(), existing.rowVersion(), existing.createdAt(), existing.updatedAt()));
        if (rows == 0) {
            throw BizException.conflict("RULE_ACCOUNTING_RULE_VERSION_CONFLICT",
                    "规则已被其他操作更新，请刷新后重试");
        }
        return toRuleResponse(ruleMapper.selectById(ruleId).orElseThrow());
    }

    /** 复制规则：名称=原名称+"_复制"（PRD §6.4），取值行全复制。 */
    @Transactional
    public AccountingRuleResponse copyRule(Long classId, Long ruleId) {
        var accountingClass = requireClass(classId);
        requireEditable(accountingClass);
        AccountingRule source = requireRule(classId, ruleId);
        String newCode = source.code() + "_C" + UUID.randomUUID().toString().replace("-", "")
                .substring(0, 6).toUpperCase();
        try {
            ruleMapper.insert(new AccountingRule(null, classId, newCode, source.name() + COPY_SUFFIX,
                    source.description(), source.filterGroupId(), source.displayOrder(),
                    source.effectiveFrom(), source.effectiveTo(), AccountingRule.STATUS_DRAFT,
                    "copy-" + UUID.randomUUID(), null, null, null));
        } catch (DuplicateKeyException e) {
            throw BizException.conflict("RULE_ACCOUNTING_RULE_CODE_DUPLICATED",
                    "规则编码在分类内已存在：" + newCode);
        }
        AccountingRule copied = ruleMapper.selectByClassIdAndCode(classId, newCode).orElseThrow();
        for (AccountingRuleField field : ruleFieldMapper.selectByRuleId(ruleId)) {
            ruleFieldMapper.insert(new AccountingRuleField(null, copied.id(), field.voucherFieldCode(),
                    field.valueMethod(), field.sourceField(), field.mappingDefId(),
                    field.constantValue(), field.symbol(), field.concatOrder(), null, null, null));
        }
        return toRuleResponse(copied);
    }

    /** 删除规则（级联删取值行）。 */
    @Transactional
    public void deleteRule(Long classId, Long ruleId) {
        var accountingClass = requireClass(classId);
        requireEditable(accountingClass);
        requireRule(classId, ruleId);
        ruleFieldMapper.deleteByRuleId(ruleId);
        ruleMapper.deleteById(ruleId);
    }

    /** 停用/恢复规则（CAS）。 */
    @Transactional
    public void setRuleStatus(Long classId, Long ruleId, boolean disable) {
        var accountingClass = requireClass(classId);
        requireEditable(accountingClass);
        AccountingRule existing = requireRule(classId, ruleId);
        String from = disable ? AccountingRule.STATUS_DRAFT : AccountingRule.STATUS_DISABLED;
        String to = disable ? AccountingRule.STATUS_DISABLED : AccountingRule.STATUS_DRAFT;
        if (!from.equals(existing.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_RULE_STATUS_CONFLICT",
                    "规则状态不允许该操作：id=" + ruleId + ", status=" + existing.status());
        }
        int rows = ruleMapper.updateStatus(ruleId, existing.rowVersion(), from, to);
        if (rows == 0) {
            throw BizException.conflict("RULE_ACCOUNTING_RULE_VERSION_CONFLICT",
                    "规则已被其他操作更新，请刷新后重试");
        }
    }

    // ===== 取值行 =====

    /**
     * 新增/更新取值行前的共享校验：凭证表字段存在（不手输）；取值方式与必填项相容
     * （SOURCE_FIELD→sourceField 必填、MAPPING→mappingDefId 必填且存在、CONSTANT→constantValue 必填）；
     * 符号值域由 DTO 校验。
     */
    private void validateFieldLine(Long voucherTemplateId, AccountingRuleFieldRequest request) {
        var fields = voucherTemplateService.listFields(voucherTemplateId);
        if (fields.stream().noneMatch(f -> request.voucherFieldCode().equals(f.fieldCode()))) {
            throw BizException.badRequest("RULE_ACCOUNTING_RULE_FIELD_NOT_IN_TEMPLATE",
                    "凭证表字段不存在（不手输，须从凭证表字段元数据选择）：" + request.voucherFieldCode());
        }
        String method = request.valueMethod();
        switch (method) {
            case AccountingRuleField.METHOD_SOURCE_FIELD -> {
                if (request.sourceField() == null || request.sourceField().isBlank()) {
                    throw BizException.badRequest("RULE_ACCOUNTING_RULE_FIELD_SOURCE_REQUIRED",
                            "取值方式=SOURCE_FIELD 时必须提供来源视图列：" + request.voucherFieldCode());
                }
            }
            case AccountingRuleField.METHOD_MAPPING -> {
                if (request.mappingDefId() == null) {
                    throw BizException.badRequest("RULE_ACCOUNTING_RULE_FIELD_MAPPING_REQUIRED",
                            "取值方式=MAPPING 时必须提供映射定义：" + request.voucherFieldCode());
                }
                if (mappingDefMapper.selectById(request.mappingDefId()).isEmpty()) {
                    throw BizException.badRequest("RULE_ACCOUNTING_RULE_FIELD_MAPPING_NOT_FOUND",
                            "映射定义不存在：mappingDefId=" + request.mappingDefId());
                }
            }
            case AccountingRuleField.METHOD_CONSTANT -> {
                if (request.constantValue() == null) {
                    throw BizException.badRequest("RULE_ACCOUNTING_RULE_FIELD_CONSTANT_REQUIRED",
                            "取值方式=CONSTANT 时必须提供常数值：" + request.voucherFieldCode());
                }
            }
            default -> throw BizException.badRequest("RULE_ACCOUNTING_RULE_FIELD_METHOD_INVALID",
                    "取值方式须为 SOURCE_FIELD/MAPPING/CONSTANT 之一：" + method);
        }
    }

    /** 新增取值行（凭证表字段存在 + 取值方式相容校验）。 */
    @Transactional
    public AccountingRuleFieldResponse addFieldLine(Long classId, Long ruleId,
                                                    AccountingRuleFieldRequest request) {
        var accountingClass = requireClass(classId);
        requireEditable(accountingClass);
        AccountingRule rule = requireRule(classId, ruleId);
        validateFieldLine(accountingClass.voucherTemplateId(), request);
        ruleFieldMapper.insert(new AccountingRuleField(null, ruleId, request.voucherFieldCode(),
                request.valueMethod(), request.sourceField(), request.mappingDefId(),
                request.constantValue(), request.symbol(), request.concatOrder(), null, null, null));
        return toFieldResponse(ruleFieldMapper.selectByRuleId(ruleId).stream()
                .filter(f -> request.voucherFieldCode().equals(f.voucherFieldCode())
                        && request.concatOrder().equals(f.concatOrder()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("取值行插入后读取失败")));
    }

    /** 更新取值行（乐观锁 rowVersion，冲突 409）。 */
    @Transactional
    public AccountingRuleFieldResponse updateFieldLine(Long classId, Long ruleId, Long fieldId,
                                                       AccountingRuleFieldRequest request) {
        var accountingClass = requireClass(classId);
        requireEditable(accountingClass);
        AccountingRule rule = requireRule(classId, ruleId);
        AccountingRuleField existing = requireFieldLine(ruleId, fieldId);
        validateFieldLine(accountingClass.voucherTemplateId(), request);
        int rows = ruleFieldMapper.update(new AccountingRuleField(existing.id(), ruleId,
                request.voucherFieldCode(), request.valueMethod(), request.sourceField(),
                request.mappingDefId(), request.constantValue(), request.symbol(),
                request.concatOrder(), existing.rowVersion(), existing.createdAt(), existing.updatedAt()));
        if (rows == 0) {
            throw BizException.conflict("RULE_ACCOUNTING_RULE_FIELD_VERSION_CONFLICT",
                    "取值行已被其他操作更新，请刷新后重试");
        }
        return toFieldResponse(ruleFieldMapper.selectById(fieldId).orElseThrow());
    }

    /** 删除取值行。 */
    @Transactional
    public void deleteFieldLine(Long classId, Long ruleId, Long fieldId) {
        var accountingClass = requireClass(classId);
        requireEditable(accountingClass);
        requireRule(classId, ruleId);
        requireFieldLine(ruleId, fieldId);
        ruleFieldMapper.deleteById(fieldId, ruleId);
    }

    // ===== 冻结前校验（分类维度；事件级校验在 AccountingEventService 聚合） =====

    /**
     * 分类冻结前校验明细（收集式，空 = 通过）：至少一条非停用规则；凭证表全部必输字段均有
     * 取值逻辑（该分类全部非停用规则取值行并集覆盖，概要设计 §5.3「凭证表必输字段均有取值
     * 逻辑方可冻结」）；取值行映射引用有效；数值凭证字段只能配一行取值（ADR-0008 配套守卫）。
     */
    @Transactional(readOnly = true)
    public List<String> validateForFreeze(AccountingClass accountingClass) {
        List<String> errors = new ArrayList<>();
        List<AccountingRule> rules = ruleMapper.selectByClassId(accountingClass.id()).stream()
                .filter(r -> AccountingRule.STATUS_DRAFT.equals(r.status()))
                .toList();
        if (rules.isEmpty()) {
            errors.add("会计分类至少需要一条非停用规则（一行分录）：" + accountingClass.code());
            return errors;
        }
        var templateFields = voucherTemplateService.listFields(accountingClass.voucherTemplateId());
        // 必输覆盖：凭证表必输字段 ∈ 取值行并集（非停用规则）
        Set<String> covered = new HashSet<>();
        for (AccountingRule rule : rules) {
            List<AccountingRuleField> fields = ruleFieldMapper.selectByRuleId(rule.id());
            for (AccountingRuleField field : fields) {
                covered.add(field.voucherFieldCode());
                if (AccountingRuleField.METHOD_MAPPING.equals(field.valueMethod())
                        && (field.mappingDefId() == null
                        || mappingDefMapper.selectById(field.mappingDefId()).isEmpty())) {
                    errors.add("取值行映射定义引用无效：rule=" + rule.code()
                            + ", field=" + field.voucherFieldCode()
                            + ", mappingDefId=" + field.mappingDefId());
                }
            }
            validateNumericFieldLines(accountingClass, rule, fields, templateFields, errors);
        }
        for (var templateField : templateFields) {
            if (Boolean.TRUE.equals(templateField.required()) && !covered.contains(templateField.fieldCode())) {
                errors.add("凭证表必输字段缺少取值逻辑：" + templateField.fieldCode()
                        + "(" + templateField.fieldName() + ")");
            }
        }
        return errors;
    }

    /**
     * 数值凭证字段单行守卫（ADR-0008「配套守卫」，概要设计 §5.3）：NUMBER/DECIMAL 类型的凭证字段
     * 配置多于一行取值即拒绝冻结——运行期同字段多段按 concat_order 升序「字符串拼接」合并
     * （accounting.ForwardProcessor.computeFields），数值字段多行会拼出 "100200" 类错误金额，
     * 必须在冻结处拦截，使运行期不存在该形态。
     */
    private void validateNumericFieldLines(AccountingClass accountingClass, AccountingRule rule,
                                           List<AccountingRuleField> fields,
                                           List<VoucherTemplateFieldResponse> templateFields,
                                           List<String> errors) {
        Map<String, Long> lineCounts = new LinkedHashMap<>();
        for (AccountingRuleField field : fields) {
            lineCounts.merge(field.voucherFieldCode(), 1L, Long::sum);
        }
        for (Map.Entry<String, Long> lineCount : lineCounts.entrySet()) {
            if (lineCount.getValue() <= 1) {
                continue;
            }
            boolean numeric = templateFields.stream().anyMatch(tf -> tf.fieldCode().equals(lineCount.getKey())
                    && ("NUMBER".equals(tf.fieldType()) || "DECIMAL".equals(tf.fieldType())));
            if (numeric) {
                errors.add("数值凭证字段[" + lineCount.getKey() + "]配置了 " + lineCount.getValue()
                        + " 行取值，须为 1 行（多行运行期将按字符串拼接产生错误金额）"
                        + "[RULE_ACCOUNTING_RULE_FIELD_NUMERIC_MULTI_LINE]：class=" + accountingClass.code()
                        + ", rule=" + rule.code() + ", field=" + lineCount.getKey()
                        + ", rows=" + lineCount.getValue());
            }
        }
    }

    /** 分类级 /validate 端点 */
    @Transactional(readOnly = true)
    public List<String> validate(Long id) {
        return validateForFreeze(requireClass(id));
    }

    // ===== 样本预览（不写正式账） =====

    /**
     * 事件级样本预览：对每条样本行模拟执行——场景分类命中（FilterEvaluator，零命中/多命中
     * 记失败不取第一条，概要设计 §5.3）→ 命中分类的规则（规则筛选收窄 + 有效期）→ 取值行
     * 生成凭证字段值（SOURCE_FIELD/MAPPING/CONSTANT + 拼接 + 符号）。只读，不写账。
     *
     * <p>样本行缺省从事件来源基准视图取样（受限只读通道），亦可显式传入
     * （行值为字符串，FilterEvaluator 行值转换支持十进制字符串/日期文本）。
     */
    @Transactional(readOnly = true)
    public EventClassPreviewResponse preview(Long eventId, EventClassPreviewRequest request) {
        AccountingEvent event = accountingEventMapper.selectById(eventId)
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_EVENT_NOT_FOUND",
                        "会计事件不存在：id=" + eventId));
        EventSource source = eventSourceMapper.selectById(event.eventSourceId())
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_EVENT_SOURCE_NOT_FOUND",
                        "事件来源不存在：eventSourceId=" + event.eventSourceId()));
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> rowKeys = new ArrayList<>();
        if (request.sampleRows() == null || request.sampleRows().isEmpty()) {
            var sample = eventSourceSqlService.query("SELECT * FROM " + source.baseView(),
                    List.of(), EventSourceSqlService.MAX_PREVIEW_ROWS);
            for (List<String> row : sample.rows()) {
                Map<String, Object> rowMap = new LinkedHashMap<>();
                for (int i = 0; i < sample.columns().size(); i++) {
                    rowMap.put(sample.columns().get(i), row.get(i));
                }
                rows.add(rowMap);
                rowKeys.add(String.valueOf(rowMap.getOrDefault("target_id", rows.size())));
            }
        } else {
            for (Map<String, String> row : request.sampleRows()) {
                rows.add(new LinkedHashMap<>(row));
                rowKeys.add(String.valueOf(row.getOrDefault("target_id", String.valueOf(rows.size() + 1))));
            }
        }

        List<AccountingClass> classes = classMapper.selectByEventId(eventId).stream()
                .filter(c -> AccountingClass.STATUS_DRAFT.equals(c.status()))
                .toList();
        List<FilterFieldMeta> metas = filterFieldMetaMapper.selectAll();
        List<EventClassPreviewResponse.RowPreview> previews = new ArrayList<>();
        for (int r = 0; r < rows.size(); r++) {
            Map<String, Object> row = rows.get(r);
            List<String> errors = new ArrayList<>();
            // 1) 场景分类命中：全部非停用分类逐一 FilterEvaluator 求值（零命中/多命中即失败）
            List<AccountingClass> matched = new ArrayList<>();
            for (AccountingClass accountingClass : classes) {
                try {
                    if (matchesFilter(accountingClass.filterGroupId(), metas, row)) {
                        matched.add(accountingClass);
                    }
                } catch (com.fmp.accounting.rule.domain.FilterEvaluationException e) {
                    errors.add("分类条件求值失败：" + accountingClass.code() + " - " + e.getMessage());
                }
            }
            if (matched.isEmpty()) {
                errors.add("场景分类零命中：该行不满足任何分类条件（执行时记失败）");
            } else if (matched.size() > 1) {
                errors.add("场景分类多命中：" + matched.stream().map(AccountingClass::code)
                        .reduce((a, b) -> a + "," + b).orElse("") + "（执行时记失败，不取第一条）");
            }
            // 2) 命中分类的规则取值（预览输出首个命中分类的凭证草稿；多命中已在错误明细标注）
            Map<String, String> voucher = new LinkedHashMap<>();
            if (matched.size() == 1) {
                AccountingClass hit = matched.get(0);
                for (AccountingRule rule : ruleMapper.selectByClassId(hit.id()).stream()
                        .filter(rl -> AccountingRule.STATUS_DRAFT.equals(rl.status())).toList()) {
                    try {
                        if (!matchesFilter(rule.filterGroupId(), metas, row)) {
                            continue;
                        }
                    } catch (com.fmp.accounting.rule.domain.FilterEvaluationException e) {
                        errors.add("规则条件求值失败：" + rule.code() + " - " + e.getMessage());
                        continue;
                    }
                    voucher.putAll(buildVoucherDraft(rule, row, errors));
                }
            }
            previews.add(new EventClassPreviewResponse.RowPreview(rowKeys.get(r), voucher, errors));
        }
        return new EventClassPreviewResponse(rows.size(), previews);
    }

    /** 分类级 /preview：单分类样本取值（规则行 + 取值行生成凭证草稿） */
    @Transactional(readOnly = true)
    public ClassPreviewResponse previewClass(Long classId, ClassPreviewRequest request) {
        AccountingClass accountingClass = requireClass(classId);
        AccountingEvent event = requireEvent(accountingClass.accountingEventId());
        EventSource source = eventSourceMapper.selectById(event.eventSourceId())
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_EVENT_SOURCE_NOT_FOUND",
                        "事件来源不存在"));
        int maxRows = request.maxRows() == null ? 20
                : Math.min(request.maxRows(), EventSourceSqlService.MAX_PREVIEW_ROWS);
        var sample = eventSourceSqlService.query("SELECT * FROM " + source.baseView(),
                List.of(), maxRows);
        List<FilterFieldMeta> metas = filterFieldMetaMapper.selectAll();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (List<String> row : sample.rows()) {
            Map<String, Object> rowMap = new LinkedHashMap<>();
            for (int i = 0; i < sample.columns().size(); i++) {
                rowMap.put(sample.columns().get(i), row.get(i));
            }
            rows.add(rowMap);
        }
        List<Map<String, String>> vouchers = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            for (AccountingRule rule : ruleMapper.selectByClassId(classId).stream()
                    .filter(rl -> AccountingRule.STATUS_DRAFT.equals(rl.status())).toList()) {
                try {
                    if (!matchesFilter(rule.filterGroupId(), metas, row)) {
                        continue;
                    }
                } catch (com.fmp.accounting.rule.domain.FilterEvaluationException e) {
                    errors.add("规则条件求值失败：" + rule.code() + " - " + e.getMessage());
                    continue;
                }
                vouchers.add(buildVoucherDraft(rule, row, errors));
            }
        }
        return new ClassPreviewResponse(sample.columns(), rows.size(), vouchers, errors);
    }

    // ===== 私有辅助 =====

    /** 筛选组求值（可空=命中全部；结构合法性由 FilterEvaluator 求值时校验） */
    private boolean matchesFilter(Long filterGroupId, List<FilterFieldMeta> metas,
                                  Map<String, Object> row) {
        if (filterGroupId == null) {
            return true;
        }
        FilterGroup root = filterGroupMapper.selectById(filterGroupId)
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_CLASS_FILTER_GROUP_NOT_FOUND",
                        "筛选组不存在：filterGroupId=" + filterGroupId));
        List<FilterGroup> groups = new ArrayList<>();
        List<FilterCondition> conditions = new ArrayList<>();
        loadGroupTree(filterGroupId, groups, conditions, new HashSet<>());
        return FilterEvaluator.evaluate(root, groups, conditions, metas, row);
    }

    /** 递归加载条件组树（visited 防环） */
    private void loadGroupTree(Long groupId, List<FilterGroup> groups,
                               List<FilterCondition> conditions, Set<Long> visited) {
        if (!visited.add(groupId)) {
            return;
        }
        FilterGroup group = filterGroupMapper.selectById(groupId)
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_CLASS_FILTER_GROUP_NOT_FOUND",
                        "筛选组不存在：filterGroupId=" + groupId));
        groups.add(group);
        conditions.addAll(filterConditionMapper.selectByGroupId(groupId));
        for (FilterGroup child : filterGroupMapper.selectByParentGroupId(groupId)) {
            loadGroupTree(child.id(), groups, conditions, visited);
        }
    }

    /**
     * 单规则凭证草稿：取值行按凭证字段分组 → 拼接段按 concat_order 升序拼接 → 符号逐段取反。
     * MAPPING 取值经 MappingExecutor（映射行由 MappingDefService 加载，预览期来自当前配置）。
     *
     * <p>符号取反语义与失败半径均与运行期 {@code accounting.ForwardProcessor.computeFields}
     * 保持一致：symbol=-1 逐段取反（对能解析为数字的段取相反数），任一段取值/取反失败 →
     * 整份草稿为空并记录错误（与运行期 ValueOutcome(null)、规则不产出任何值同口径）——
     * ADR-0008「配套守卫」。rule 模块不依赖 accounting（ArchUnit），此处为运行期规则的
     * 镜像实现，改一处须同步另一处。已知分歧（不在本工单处理范围）：来源列为空白字符串时
     * 预览视为取值成功、运行期按失败处理（computeFields 对 null/blank 均失败）。
     */
    private Map<String, String> buildVoucherDraft(AccountingRule rule,
                                                  Map<String, Object> row, List<String> errors) {
        Map<String, String> voucher = new LinkedHashMap<>();
        Map<String, List<AccountingRuleField>> byField = new LinkedHashMap<>();
        for (AccountingRuleField field : ruleFieldMapper.selectByRuleId(rule.id())) {
            byField.computeIfAbsent(field.voucherFieldCode(), k -> new ArrayList<>()).add(field);
        }
        for (Map.Entry<String, List<AccountingRuleField>> entry : byField.entrySet()) {
            StringBuilder joined = new StringBuilder();
            List<AccountingRuleField> segments = entry.getValue().stream()
                    .sorted(java.util.Comparator.comparingInt(f -> f.concatOrder() == null ? 0 : f.concatOrder()))
                    .toList();
            for (AccountingRuleField segment : segments) {
                String value;
                switch (segment.valueMethod()) {
                    case AccountingRuleField.METHOD_SOURCE_FIELD -> {
                        Object raw = row.get(segment.sourceField());
                        value = raw == null ? null : String.valueOf(raw);
                        if (value == null) {
                            errors.add("来源列值为空：rule=" + rule.code() + ", field="
                                    + segment.voucherFieldCode() + ", source=" + segment.sourceField());
                            return new LinkedHashMap<>();
                        }
                    }
                    case AccountingRuleField.METHOD_MAPPING -> {
                        if (segment.mappingDefId() == null
                                || mappingDefMapper.selectById(segment.mappingDefId()).isEmpty()) {
                            errors.add("映射引用缺失或无效：rule=" + rule.code() + ", field="
                                    + segment.voucherFieldCode());
                            return new LinkedHashMap<>();
                        }
                        // 映射执行走单源实现（预览期来自当前配置行，运行期来自事件级快照，红线第 4 条）
                        List<MappingExecutor.MappingItemSnapshot> items = mappingItemMapper
                                .selectByMappingId(segment.mappingDefId()).stream()
                                .map(item -> new MappingExecutor.MappingItemSnapshot(item.targetField(),
                                        item.valueMethod(), item.sourceField(), item.constantValue(),
                                        item.valueSetId(), item.concatOrder()))
                                .toList();
                        var result = MappingExecutor.execute(items, row, loadValueSetLabels(items));
                        if (result.hasErrors()) {
                            result.errors().forEach(e -> errors.add("映射执行失败：" + rule.code()
                                    + ", field=" + segment.voucherFieldCode() + " - " + e.message()));
                            return new LinkedHashMap<>();
                        }
                        value = result.values().get(segment.voucherFieldCode());
                        if (value == null) {
                            errors.add("映射结果缺少目标字段：" + segment.voucherFieldCode()
                                    + "（映射定义 targetField 须与凭证字段编码对应）");
                            return new LinkedHashMap<>();
                        }
                    }
                    case AccountingRuleField.METHOD_CONSTANT -> value = segment.constantValue();
                    default -> {
                        errors.add("取值方式非法：" + segment.valueMethod());
                        return new LinkedHashMap<>();
                    }
                }
                if (value == null) {
                    continue;
                }
                // 符号：-1 逐段取反（语义镜像运行期 ForwardProcessor.computeFields，见方法注释）：
                // 数值段取相反数，文本段取反确定性失败——失败说明与运行期同文
                if ("-1".equals(segment.symbol()) && !value.isBlank()) {
                    try {
                        value = new java.math.BigDecimal(value).negate().toPlainString();
                    } catch (NumberFormatException e) {
                        errors.add("数值字段取值非数字（字段 " + segment.voucherFieldCode()
                                + "，值 " + value + "）");
                        return new LinkedHashMap<>();
                    }
                }
                joined.append(value);
            }
            String finalValue = joined.length() == 0 ? null : joined.toString();
            voucher.put(entry.getKey(), finalValue);
        }
        return voucher;
    }

    /** 值集快照解析表（valueSetId → itemCode → itemLabel；MappingExecutor 契约） */
    private Map<Long, Map<String, String>> loadValueSetLabels(List<MappingExecutor.MappingItemSnapshot> items) {
        Map<Long, Map<String, String>> labels = new LinkedHashMap<>();
        for (MappingExecutor.MappingItemSnapshot item : items) {
            if (item.valueSetId() == null || labels.containsKey(item.valueSetId())) {
                continue;
            }
            Map<String, String> codeLabel = new LinkedHashMap<>();
            for (var valueItem : valueSetReadService.listItems(item.valueSetId())) {
                codeLabel.put(valueItem.itemCode(), valueItem.itemLabel());
            }
            labels.put(item.valueSetId(), codeLabel);
        }
        return labels;
    }

    private void requireEditable(AccountingClass accountingClass) {
        if (AccountingClass.STATUS_DISABLED.equals(accountingClass.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_CLASS_DISABLED",
                    "会计分类已停用，请先恢复：id=" + accountingClass.id());
        }
    }

    private AccountingClass requireClass(Long id) {
        return classMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_CLASS_NOT_FOUND",
                        "会计分类不存在：id=" + id));
    }

    private AccountingRule requireRule(Long classId, Long ruleId) {
        return ruleMapper.selectById(ruleId)
                .filter(r -> classId.equals(r.accountingClassId()))
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_RULE_NOT_FOUND",
                        "会计规则不存在：classId=" + classId + ", ruleId=" + ruleId));
    }

    private AccountingRuleField requireFieldLine(Long ruleId, Long fieldId) {
        return ruleFieldMapper.selectById(fieldId)
                .filter(f -> ruleId.equals(f.accountingRuleId()))
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_RULE_FIELD_NOT_FOUND",
                        "取值行不存在：ruleId=" + ruleId + ", fieldId=" + fieldId));
    }

    private AccountingEvent requireEvent(Long eventId) {
        return accountingEventMapper.selectById(eventId)
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_EVENT_NOT_FOUND",
                        "会计事件不存在：eventId=" + eventId));
    }

    private SubEvent requireSubEvent(Long subEventId) {
        return subEventMapper.selectById(subEventId)
                .orElseThrow(() -> BizException.notFound("RULE_SUB_EVENT_NOT_FOUND",
                        "子事件不存在：subEventId=" + subEventId));
    }

    private void requireVoucherTemplate(Long voucherTemplateId) {
        try {
            voucherTemplateService.get(voucherTemplateId);
        } catch (RuntimeException e) {
            throw BizException.badRequest("RULE_ACCOUNTING_CLASS_TEMPLATE_NOT_FOUND",
                    "凭证表不存在：voucherTemplateId=" + voucherTemplateId);
        }
    }

    private static AccountingClassResponse toResponse(AccountingClass accountingClass) {
        return new AccountingClassResponse(accountingClass.id(), accountingClass.code(),
                accountingClass.name(), accountingClass.description(),
                accountingClass.accountingEventId(), accountingClass.subEventId(),
                accountingClass.voucherTemplateId(), accountingClass.filterGroupId(),
                accountingClass.effectiveFrom(), accountingClass.effectiveTo(),
                accountingClass.status(), accountingClass.rowVersion(),
                accountingClass.createdAt(), accountingClass.updatedAt());
    }

    private static AccountingRuleResponse toRuleResponse(AccountingRule rule) {
        return new AccountingRuleResponse(rule.id(), rule.accountingClassId(), rule.code(),
                rule.name(), rule.description(), rule.filterGroupId(), rule.displayOrder(),
                rule.effectiveFrom(), rule.effectiveTo(), rule.status(), rule.rowVersion(),
                rule.createdAt(), rule.updatedAt());
    }

    private static AccountingRuleFieldResponse toFieldResponse(AccountingRuleField field) {
        return new AccountingRuleFieldResponse(field.id(), field.accountingRuleId(),
                field.voucherFieldCode(), field.valueMethod(), field.sourceField(),
                field.mappingDefId(), field.constantValue(), field.symbol(), field.concatOrder(),
                field.rowVersion(), field.createdAt(), field.updatedAt());
    }
}
