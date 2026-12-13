package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.api.AccountingEventCreateRequest;
import com.fmp.accounting.rule.api.AccountingEventResponse;
import com.fmp.accounting.rule.api.AccountingEventUpdateRequest;
import com.fmp.accounting.rule.api.ReleaseResponse;
import com.fmp.accounting.rule.api.SubEventCreateRequest;
import com.fmp.accounting.rule.api.SubEventResponse;
import com.fmp.accounting.rule.api.SubEventUpdateRequest;
import com.fmp.accounting.masterdata.service.VoucherTemplateService;
import com.fmp.accounting.rule.domain.AccountingClass;
import com.fmp.accounting.rule.domain.AccountingEvent;
import com.fmp.accounting.rule.domain.AccountingRule;
import com.fmp.accounting.rule.domain.AccountingRuleField;
import com.fmp.accounting.rule.domain.EventSource;
import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.rule.domain.SubEvent;
import com.fmp.accounting.rule.domain.ViewColumn;
import com.fmp.accounting.rule.infra.AccountingClassMapper;
import com.fmp.accounting.rule.infra.AccountingEventMapper;
import com.fmp.accounting.rule.infra.AccountingRuleFieldMapper;
import com.fmp.accounting.rule.infra.AccountingRuleMapper;
import com.fmp.accounting.rule.infra.EventSourceMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.rule.infra.SubEventMapper;
import com.fmp.accounting.rule.infra.TargetViewWhitelistMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.CanonicalJson;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 会计事件用例（P4-02BE）：事件与子事件 CRUD + 冲销事件三属性 + 冻结/解冻（rule_release 快照）。
 *
 * <p>事件与来源一对一（{@code eventSourceId} 为绑定身份，一经创建不可变）；事件头四个账务
 * 字段映射与子事件四个字段映射均为来源视图列名，保存/冻结前经 {@code information_schema.columns}
 * 校验存在性（不手输列名，概要设计 §5.3）。冲销事件（{@code reverseBaseOriginal}=TRUE，
 * ADR-0006）冻结校验：正向事件引用存在且已冻结且非冲销事件、关联键两侧字段存在于各自逻辑视图
 * 且类型相容（数值/字符/日期时间族归组）、无借贷结构校验（复制语义保证结构恒成立）。
 *
 * <p>冻结把三属性连同子事件内联进 rule_release（config_type='accounting_event'）：
 * content 内联事件头全部属性 + 子事件行 + 来源身份带出；dependency 内联来源视图列元数据与
 * 正向事件关键属性（冲销执行批据此定位 A 表与正向凭证，无需回查当前配置，红线第 4 条）。
 * 解冻为原地 FROZEN→DRAFT CAS（lead 2026-11-22 裁决，event_source 先例）。
 *
 * <p>一期单组织口径：子事件公司段字段（companyField）可空（目标层无组织列，概要设计 §5.3
 * 「公司段完整」校验在二期多组织启用后收紧）。
 */
@Service
public class AccountingEventService {

    /** 配置状态缺省值：创建一律 DRAFT，状态由冻结/解冻专用端点变更（账务红线第 5 条） */
    private static final String DEFAULT_STATUS = "DRAFT";

    private static final String DRAFT = "DRAFT";
    private static final String FROZEN = "FROZEN";

    /** 会计事件冻结快照配置类型 */
    public static final String CONFIG_TYPE_ACCOUNTING_EVENT = "accounting_event";

    /** 无登录上下文时的操作人缺省值（与 RuleReleaseService 一致） */
    private static final String DEFAULT_OPERATOR = "system";

    /** 类型相容族（information_schema.columns.data_type 归组；冲销关联键两侧同族即可） */
    private static final Set<String> NUMERIC_TYPES =
            Set.of("smallint", "integer", "bigint", "numeric", "real", "double precision");
    private static final Set<String> CHARACTER_TYPES =
            Set.of("character varying", "character", "text", "name");
    private static final Set<String> DATETIME_TYPES =
            Set.of("date", "timestamp without time zone", "timestamp with time zone", "time without time zone");

    private final AccountingEventMapper accountingEventMapper;
    private final SubEventMapper subEventMapper;
    private final EventSourceMapper eventSourceMapper;
    private final TargetViewWhitelistMapper targetViewWhitelistMapper;
    private final ReleaseSnapshotService releaseSnapshotService;
    private final AccountingClassMapper accountingClassMapper;
    private final AccountingRuleMapper accountingRuleMapper;
    private final AccountingRuleFieldMapper accountingRuleFieldMapper;
    private final AccountingClassService accountingClassService;
    private final VoucherTemplateService voucherTemplateService;
    private final MappingItemMapper mappingItemMapper;
    private final RuleDependencySnapshotService ruleDependencySnapshotService;

    public AccountingEventService(AccountingEventMapper accountingEventMapper,
                                  SubEventMapper subEventMapper,
                                  EventSourceMapper eventSourceMapper,
                                  TargetViewWhitelistMapper targetViewWhitelistMapper,
                                  ReleaseSnapshotService releaseSnapshotService,
                                  AccountingClassMapper accountingClassMapper,
                                  AccountingRuleMapper accountingRuleMapper,
                                  AccountingRuleFieldMapper accountingRuleFieldMapper,
                                  AccountingClassService accountingClassService,
                                  VoucherTemplateService voucherTemplateService,
                                  MappingItemMapper mappingItemMapper,
                                  RuleDependencySnapshotService ruleDependencySnapshotService) {
        this.accountingEventMapper = accountingEventMapper;
        this.subEventMapper = subEventMapper;
        this.eventSourceMapper = eventSourceMapper;
        this.targetViewWhitelistMapper = targetViewWhitelistMapper;
        this.releaseSnapshotService = releaseSnapshotService;
        this.accountingClassMapper = accountingClassMapper;
        this.accountingRuleMapper = accountingRuleMapper;
        this.accountingRuleFieldMapper = accountingRuleFieldMapper;
        this.accountingClassService = accountingClassService;
        this.voucherTemplateService = voucherTemplateService;
        this.mappingItemMapper = mappingItemMapper;
        this.ruleDependencySnapshotService = ruleDependencySnapshotService;
    }

    // ===== 查询 =====

    @Transactional(readOnly = true)
    public PageResponse<AccountingEventResponse> page(String codeLike, String nameLike,
                                                      String sortField, String sortOrder, PageRequest pageRequest) {
        long total = accountingEventMapper.count(codeLike, nameLike);
        var list = accountingEventMapper
                .selectPage(codeLike, nameLike, sortField, sortOrder,
                        pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(event -> toResponse(event, subEventMapper.selectByEventId(event.id())))
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    @Transactional(readOnly = true)
    public AccountingEventResponse get(Long id) {
        AccountingEvent event = requireEvent(id);
        return toResponse(event, subEventMapper.selectByEventId(id));
    }

    /** 事件来源逻辑视图列清单（前端字段选择走元数据，不手输列名）；视图须在白名单内 */
    @Transactional(readOnly = true)
    public List<ViewColumn> listViewColumns(String baseView) {
        if (targetViewWhitelistMapper.selectTargetViews().stream().noneMatch(v -> v.equalsIgnoreCase(baseView))) {
            throw BizException.badRequest("RULE_EVENT_SOURCE_INVALID_BASE_VIEW",
                    "视图不在目标层 v_tgt_* 白名单内：" + baseView);
        }
        return targetViewWhitelistMapper.selectViewColumns(baseView);
    }

    // ===== 创建 =====

    /**
     * 创建会计事件：一律 DRAFT；requestId 幂等重放；code 全局唯一；事件与来源一对一
     * （同一来源仅一个事件）；绑定身份与模式语义校验；字段映射须存在于来源视图列。
     */
    @Transactional
    public AccountingEventResponse create(AccountingEventCreateRequest request) {
        var existing = accountingEventMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            // 幂等重放：同一 requestId 返回首次创建结果
            return toResponse(existing.get(), subEventMapper.selectByEventId(existing.get().id()));
        }
        if (accountingEventMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_CODE_DUPLICATED",
                    "会计事件编码已存在：" + request.code());
        }
        EventSource source = requireSource(request.eventSourceId());
        if (!accountingEventMapper.selectByEventSourceId(source.id()).isEmpty()) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_SOURCE_BOUND",
                    "该事件来源已绑定会计事件（事件与来源一对一）：eventSourceId=" + source.id());
        }
        validateModePayload(request, source);

        try {
            var event = new AccountingEvent(null, request.code(), request.name(), request.description(),
                    request.eventSourceId(), request.accountingDateField(), request.accountingStatusField(),
                    request.remarkField(), request.bizNoField(), request.reverseBaseOriginal(),
                    request.forwardEventId(), request.reverseKeyBField(), request.reverseKeyAField(),
                    request.effectiveFrom(), request.effectiveTo(), DEFAULT_STATUS, request.requestId(),
                    null, null, null);
            accountingEventMapper.insert(event);
            return toResponse(accountingEventMapper.selectByCode(request.code()).orElseThrow(), List.of());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_CODE_DUPLICATED",
                    "会计事件编码已存在：" + request.code());
        }
    }

    // ===== 更新 =====

    /**
     * 更新会计事件：仅 DRAFT 可编辑（FROZEN 内容不可变）；乐观锁 rowVersion（冲突 409）；
     * eventSourceId 为绑定身份不可变；字段映射重新校验。
     */
    @Transactional
    public AccountingEventResponse update(Long id, AccountingEventUpdateRequest request) {
        var existing = requireEvent(id);
        if (FROZEN.equals(existing.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_FROZEN",
                    "会计事件已冻结，内容不可修改，请先解冻：id=" + id);
        }
        EventSource source = requireSource(existing.eventSourceId());
        var requestWithIdentity = new AccountingEventCreateRequest(
                existing.code(), request.name(), request.description(), existing.eventSourceId(),
                request.accountingDateField(), request.accountingStatusField(), request.remarkField(),
                request.bizNoField(), request.reverseBaseOriginal(), request.forwardEventId(),
                request.reverseKeyBField(), request.reverseKeyAField(),
                request.effectiveFrom(), request.effectiveTo(), requestId());
        validateModePayload(requestWithIdentity, source);

        int rows = accountingEventMapper.update(new AccountingEvent(existing.id(), existing.code(),
                request.name(), request.description(), existing.eventSourceId(),
                request.accountingDateField(), request.accountingStatusField(), request.remarkField(),
                request.bizNoField(), request.reverseBaseOriginal(), request.forwardEventId(),
                request.reverseKeyBField(), request.reverseKeyAField(),
                request.effectiveFrom(), request.effectiveTo(), existing.status(),
                existing.requestId(), existing.rowVersion(), existing.createdAt(), existing.updatedAt()));
        if (rows == 0) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_VERSION_CONFLICT",
                    "会计事件已被其他操作更新，请刷新后重试");
        }
        return toResponse(accountingEventMapper.selectById(id).orElseThrow(),
                subEventMapper.selectByEventId(id));
    }

    /**
     * 删除会计事件：仅 DRAFT 且未被冲销事件引用（正向事件被冲销事件引用时不可删）；
     * 先删子事件再删头。
     */
    @Transactional
    public void delete(Long id) {
        var existing = requireEvent(id);
        if (FROZEN.equals(existing.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_FROZEN",
                    "会计事件已冻结，不可删除，请先解冻：id=" + id);
        }
        if (!accountingEventMapper.selectByForwardEventId(id).isEmpty()) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_REFERENCED",
                    "会计事件被冲销事件引用，不可删除：id=" + id);
        }
        subEventMapper.deleteByEventId(id);
        accountingEventMapper.deleteById(id);
    }

    // ===== 子事件 =====

    /**
     * 新增子事件：所属事件仅 DRAFT 可编辑（FROZEN 内容不可变）；名称事件内唯一；
     * 字段映射须存在于来源视图列（companyField 一期可空）。
     */
    @Transactional
    public SubEventResponse addSubEvent(Long eventId, SubEventCreateRequest request) {
        var event = requireEvent(eventId);
        if (FROZEN.equals(event.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_FROZEN",
                    "会计事件已冻结，子事件不可修改，请先解冻：id=" + eventId);
        }
        EventSource source = requireSource(event.eventSourceId());
        List<ViewColumn> columns = targetViewWhitelistMapper.selectViewColumns(source.baseView());
        requireColumn(columns, request.primaryKeyField(), "入账基准表主键字段");
        requireOptionalColumn(columns, request.companyField(), "公司段字段");
        requireColumn(columns, request.bizNoField(), "单据号字段");
        requireColumn(columns, request.dateField(), "日期字段");
        try {
            subEventMapper.insert(new SubEvent(null, eventId, request.name(), request.description(),
                    request.primaryKeyField(), request.companyField(), request.bizNoField(),
                    request.dateField(), request.displayOrder(), null, null, null));
        } catch (DuplicateKeyException e) {
            // 并发兜底：(event_id, name) 唯一冲突，事务已中止，仅抛语义化冲突
            throw BizException.conflict("RULE_SUB_EVENT_NAME_DUPLICATED",
                    "子事件名称在事件内已存在：" + request.name());
        }
        return toSubResponse(subEventMapper.selectByEventId(eventId).stream()
                .filter(s -> request.name().equals(s.name()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("子事件插入后读取失败")));
    }

    /**
     * 更新子事件：仅所属事件 DRAFT 可编辑；乐观锁 rowVersion（冲突 409）。
     */
    @Transactional
    public SubEventResponse updateSubEvent(Long eventId, Long subEventId, SubEventUpdateRequest request) {
        var event = requireEvent(eventId);
        if (FROZEN.equals(event.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_FROZEN",
                    "会计事件已冻结，子事件不可修改，请先解冻：id=" + eventId);
        }
        SubEvent existing = requireSubEvent(eventId, subEventId);
        EventSource source = requireSource(event.eventSourceId());
        List<ViewColumn> columns = targetViewWhitelistMapper.selectViewColumns(source.baseView());
        requireColumn(columns, request.primaryKeyField(), "入账基准表主键字段");
        requireOptionalColumn(columns, request.companyField(), "公司段字段");
        requireColumn(columns, request.bizNoField(), "单据号字段");
        requireColumn(columns, request.dateField(), "日期字段");

        int rows = subEventMapper.update(new SubEvent(existing.id(), eventId, request.name(),
                request.description(), request.primaryKeyField(), request.companyField(),
                request.bizNoField(), request.dateField(), request.displayOrder(),
                existing.rowVersion(), existing.createdAt(), existing.updatedAt()));
        if (rows == 0) {
            throw BizException.conflict("RULE_SUB_EVENT_VERSION_CONFLICT",
                    "子事件已被其他操作更新，请刷新后重试");
        }
        return toSubResponse(subEventMapper.selectById(subEventId).orElseThrow());
    }

    /**
     * 删除子事件：仅所属事件 DRAFT 可删除。
     */
    @Transactional
    public void deleteSubEvent(Long eventId, Long subEventId) {
        var event = requireEvent(eventId);
        if (FROZEN.equals(event.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_FROZEN",
                    "会计事件已冻结，子事件不可删除，请先解冻：id=" + eventId);
        }
        requireSubEvent(eventId, subEventId);
        subEventMapper.deleteById(subEventId);
    }

    // ===== 冻结前校验 =====

    /**
     * 冻结前完整性校验明细（收集式，空 = 通过；概要设计 §5.3 + 逆向设计 §3.2 冻结校验新增）：
     * <ul>
     *   <li>事件与来源一对一：来源存在、事件头四个账务字段存在于来源视图；</li>
     *   <li>子事件非空且四个字段映射完整（主键/单据号/日期必填；公司段一期可空）；</li>
     *   <li>有效期 [effective_from, effective_to) 合法；</li>
     *   <li>冲销事件：正向事件引用存在且已冻结且非冲销事件；关联键两侧字段存在于各自逻辑视图
     *       且类型相容；无借贷结构校验（复制语义保证结构恒成立）。</li>
     * </ul>
     */
    @Transactional(readOnly = true)
    public List<String> validateForFreeze(AccountingEvent event) {
        List<String> errors = new ArrayList<>();
        EventSource source = requireSource(event.eventSourceId());
        List<ViewColumn> columns = targetViewWhitelistMapper.selectViewColumns(source.baseView());
        requireColumnCollect(errors, columns, event.accountingDateField(), "入账日期字段");
        requireColumnCollect(errors, columns, event.accountingStatusField(), "入账状态字段");
        requireColumnCollect(errors, columns, event.remarkField(), "账务信息字段");
        requireColumnCollect(errors, columns, event.bizNoField(), "单据编码字段");
        if (event.effectiveFrom() != null && event.effectiveTo() != null
                && !event.effectiveFrom().isBefore(event.effectiveTo())) {
            errors.add("有效期非法：effective_from 须早于 effective_to（[from, to) 口径）");
        }
        List<SubEvent> subEvents = subEventMapper.selectByEventId(event.id());
        if (subEvents.isEmpty()) {
            errors.add("会计事件至少需要一个子事件（事件冻结即整体固化）");
        }
        for (SubEvent subEvent : subEvents) {
            requireColumnCollect(errors, columns, subEvent.primaryKeyField(), "子事件入账基准表主键字段");
            requireColumnCollect(errors, columns, subEvent.bizNoField(), "子事件单据号字段");
            requireColumnCollect(errors, columns, subEvent.dateField(), "子事件日期字段");
        }
        boolean reverse = Boolean.TRUE.equals(event.reverseBaseOriginal());
        if (reverse) {
            validateReverseAttributes(event, errors);
        } else if (event.forwardEventId() != null || event.reverseKeyBField() != null
                || event.reverseKeyAField() != null) {
            errors.add("正向事件不允许配置冲销三属性（基于原单冲销=是 时才生效）");
        } else {
            // 正向事件：事件级冻结校验分类与分录完整性（03BE：至少一组完整凭证，概要设计 §5.3）
            validateClassesForFreeze(event, errors);
        }
        return errors;
    }

    /**
     * 正向事件冻结的分类/分录完整性校验（P4-03BE，概要设计 §5.3「至少能形成一组完整凭证」）：
     * 至少一个非停用分类，且每个分类通过其自身冻结前校验（规则非空、凭证表必输字段取值覆盖、
     * 映射引用有效，见 {@link AccountingClassService#validateForFreeze}）。
     * 冲销事件跳过（不配置分类与分录规则，凭三属性执行复制取反）。
     */
    private void validateClassesForFreeze(AccountingEvent event, List<String> errors) {
        List<AccountingClass> classes = accountingClassMapper.selectByEventId(event.id()).stream()
                .filter(c -> AccountingClass.STATUS_DRAFT.equals(c.status()))
                .toList();
        if (classes.isEmpty()) {
            errors.add("会计事件至少需要一个非停用会计分类（事件冻结即整体固化，§5.2）");
            return;
        }
        for (AccountingClass accountingClass : classes) {
            List<String> classErrors = accountingClassService.validateForFreeze(accountingClass);
            for (String classError : classErrors) {
                errors.add("分类[" + accountingClass.code() + "] " + classError);
            }
        }
    }

    /** 校验端点：无副作用，不写库 */
    @Transactional(readOnly = true)
    public List<String> validate(Long id) {
        return validateForFreeze(requireEvent(id));
    }

    // ===== 冻结 / 解冻 =====

    /**
     * 冻结：校验（422 拒绝）→ 打包内容与依赖（三属性连同子事件内联）→ 状态 CAS（DRAFT→FROZEN）→
     * 写 rule_release 不可变快照（config_type='accounting_event'）。
     */
    @Transactional
    public ReleaseResponse freeze(Long id, String operator) {
        var event = requireEvent(id);
        if (FROZEN.equals(event.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_ALREADY_FROZEN",
                    "会计事件已冻结，请勿重复冻结：id=" + id);
        }
        if (!DRAFT.equals(event.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_NOT_DRAFT",
                    "仅 DRAFT 状态可冻结：id=" + id + ", status=" + event.status());
        }
        List<String> errors = validateForFreeze(event);
        if (!errors.isEmpty()) {
            throw BizException.unprocessable("RULE_ACCOUNTING_EVENT_VALIDATE_FAILED",
                    "冻结前完整性校验未通过", Map.of("errors", List.copyOf(errors)));
        }

        Map<String, Object> content = buildContent(event);
        Map<String, Object> dependency = buildDependency(event);
        Long releaseId = releaseSnapshotService.snapshot(CONFIG_TYPE_ACCOUNTING_EVENT, id,
                content, dependency, normalizeOperator(operator));

        int rows = accountingEventMapper.updateStatus(id, event.rowVersion(), DRAFT, FROZEN);
        if (rows == 0) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_VERSION_CONFLICT",
                    "会计事件已被其他操作更新，请刷新后重试");
        }
        return toReleaseResponse(releaseSnapshotService.listSnapshots(CONFIG_TYPE_ACCOUNTING_EVENT, id).stream()
                .filter(r -> r.releaseId().equals(releaseId))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("快照插入后读取失败")));
    }

    /** 解冻：状态 CAS（FROZEN→DRAFT，原地）；冻结内容已由快照保留，历史版本可查 */
    @Transactional
    public void unfreeze(Long id, String operator) {
        var event = requireEvent(id);
        if (!FROZEN.equals(event.status())) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_NOT_FROZEN",
                    "会计事件未冻结，无需解冻：id=" + id + ", status=" + event.status());
        }
        int rows = accountingEventMapper.updateStatus(id, event.rowVersion(), FROZEN, DRAFT);
        if (rows == 0) {
            throw BizException.conflict("RULE_ACCOUNTING_EVENT_VERSION_CONFLICT",
                    "会计事件已被其他操作更新，请刷新后重试");
        }
    }

    /** 查询配置线全部快照（version_no 倒序；历史版本保留可查，红线第 4 条） */
    @Transactional(readOnly = true)
    public List<ReleaseResponse> listReleases(Long id) {
        requireEvent(id);
        return releaseSnapshotService.listSnapshots(CONFIG_TYPE_ACCOUNTING_EVENT, id).stream()
                .map(AccountingEventService::toReleaseResponse)
                .toList();
    }

    // ===== 私有辅助 =====

    /** 冲销事件三属性冻结校验（逆向设计 §3.2 冻结校验新增 ①②） */
    private void validateReverseAttributes(AccountingEvent event, List<String> errors) {
        if (event.forwardEventId() == null) {
            errors.add("冲销事件必须引用正向事件（基于原单冲销=是）");
            return;
        }
        if (event.forwardEventId().equals(event.id())) {
            errors.add("冲销事件不能引用自身");
            return;
        }
        var forward = accountingEventMapper.selectById(event.forwardEventId()).orElse(null);
        if (forward == null) {
            errors.add("正向事件引用不存在：forwardEventId=" + event.forwardEventId());
            return;
        }
        if (!FROZEN.equals(forward.status())) {
            errors.add("正向事件引用必须已冻结：forwardEventId=" + forward.id()
                    + ", status=" + forward.status());
        }
        if (Boolean.TRUE.equals(forward.reverseBaseOriginal())) {
            errors.add("正向事件引用不能是冲销事件：forwardEventId=" + forward.id());
        }
        if (event.reverseKeyBField() == null || event.reverseKeyBField().isBlank()
                || event.reverseKeyAField() == null || event.reverseKeyAField().isBlank()) {
            errors.add("冲销事件必须配置关联键映射（B 侧与 A 侧字段）");
            return;
        }
        // 关联键两侧字段存在于各自逻辑视图
        var forwardSource = requireSource(forward.eventSourceId());
        List<ViewColumn> bColumns = targetViewWhitelistMapper.selectViewColumns(requireSource(event.eventSourceId()).baseView());
        List<ViewColumn> aColumns = targetViewWhitelistMapper.selectViewColumns(forwardSource.baseView());
        var bField = requireColumnCollect(errors, bColumns, event.reverseKeyBField(), "关联键 B 侧字段");
        var aField = requireColumnCollect(errors, aColumns, event.reverseKeyAField(), "关联键 A 侧字段");
        // 类型相容（同族即可：数值/字符/日期时间；复制定位按值等值比较）
        if (bField != null && aField != null && !compatible(bField.dataType(), aField.dataType())) {
            errors.add("关联键两侧字段类型不相容：B." + event.reverseKeyBField()
                    + "(" + bField.dataType() + ") vs A." + event.reverseKeyAField()
                    + "(" + aField.dataType() + ")");
        }
    }

    /** 模式语义一致性（保存时即拦截）：冲销事件三属性齐备；正向事件不带冲销属性 */
    private void validateModePayload(AccountingEventCreateRequest request, EventSource source) {
        boolean reverse = Boolean.TRUE.equals(request.reverseBaseOriginal());
        List<ViewColumn> columns = targetViewWhitelistMapper.selectViewColumns(source.baseView());
        requireColumn(columns, request.accountingDateField(), "入账日期字段");
        requireColumn(columns, request.accountingStatusField(), "入账状态字段");
        requireColumn(columns, request.remarkField(), "账务信息字段");
        requireColumn(columns, request.bizNoField(), "单据编码字段");
        if (reverse) {
            if (request.forwardEventId() == null) {
                throw BizException.badRequest("RULE_ACCOUNTING_EVENT_FORWARD_REQUIRED",
                        "冲销事件必须引用正向事件（基于原单冲销=是）");
            }
            if (request.reverseKeyBField() == null || request.reverseKeyBField().isBlank()
                    || request.reverseKeyAField() == null || request.reverseKeyAField().isBlank()) {
                throw BizException.badRequest("RULE_ACCOUNTING_EVENT_KEY_MAP_REQUIRED",
                        "冲销事件必须配置关联键映射（B 侧与 A 侧字段）");
            }
        } else if (request.forwardEventId() != null || request.reverseKeyBField() != null
                || request.reverseKeyAField() != null) {
            throw BizException.badRequest("RULE_ACCOUNTING_EVENT_REVERSE_ATTRS_NOT_ALLOWED",
                    "正向事件不允许配置冲销三属性（基于原单冲销=是 时才生效）");
        }
    }

    /** 冻结内容：事件头全部属性（来源身份带出）+ 三属性 + 子事件行 */
    private Map<String, Object> buildContent(AccountingEvent event) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("code", event.code());
        content.put("name", event.name());
        content.put("description", event.description());
        EventSource source = requireSource(event.eventSourceId());
        content.put("eventSourceId", source.id());
        content.put("eventSourceCode", source.code());
        content.put("sourceMode", source.sourceMode());
        content.put("targetType", source.targetType());
        content.put("baseView", source.baseView());
        content.put("accountingDateField", event.accountingDateField());
        content.put("accountingStatusField", event.accountingStatusField());
        content.put("remarkField", event.remarkField());
        content.put("bizNoField", event.bizNoField());
        content.put("reverseBaseOriginal", event.reverseBaseOriginal());
        content.put("forwardEventId", event.forwardEventId());
        content.put("reverseKeyBField", event.reverseKeyBField());
        content.put("reverseKeyAField", event.reverseKeyAField());
        content.put("effectiveFrom", event.effectiveFrom() == null ? null : event.effectiveFrom().toString());
        content.put("effectiveTo", event.effectiveTo() == null ? null : event.effectiveTo().toString());
        List<Map<String, Object>> subEvents = new ArrayList<>();
        for (SubEvent subEvent : subEventMapper.selectByEventId(event.id())) {
            Map<String, Object> sub = new LinkedHashMap<>();
            sub.put("id", subEvent.id());
            sub.put("name", subEvent.name());
            sub.put("description", subEvent.description());
            sub.put("primaryKeyField", subEvent.primaryKeyField());
            sub.put("companyField", subEvent.companyField());
            sub.put("bizNoField", subEvent.bizNoField());
            sub.put("dateField", subEvent.dateField());
            sub.put("displayOrder", subEvent.displayOrder());
            subEvents.add(sub);
        }
        content.put("subEvents", subEvents);
        // 正向事件：全部非停用分类连同比录取值内联（事件级冻结产品抓手，§5.2；冲销事件无分类）
        if (!Boolean.TRUE.equals(event.reverseBaseOriginal())) {
            List<Map<String, Object>> classes = new ArrayList<>();
            for (AccountingClass accountingClass : accountingClassMapper.selectByEventId(event.id()).stream()
                    .filter(c -> AccountingClass.STATUS_DRAFT.equals(c.status()))
                    .toList()) {
                classes.add(buildClassSnapshot(accountingClass));
            }
            content.put("classes", classes);
        }
        return content;
    }

    /**
     * 分类快照节点（含场景筛选树与全部规则取值行，AST 全量内联）：
     * 结构与 {@code RuleDependencySnapshotService.buildGroupNode} 的筛选树同源。
     */
    private Map<String, Object> buildClassSnapshot(AccountingClass accountingClass) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", accountingClass.id());
        node.put("code", accountingClass.code());
        node.put("name", accountingClass.name());
        node.put("subEventId", accountingClass.subEventId());
        node.put("voucherTemplateId", accountingClass.voucherTemplateId());
        node.put("filterGroup", accountingClass.filterGroupId() == null ? null
                : ruleDependencySnapshotService.snapshotFilterGroupTree(accountingClass.filterGroupId()));
        node.put("effectiveFrom", accountingClass.effectiveFrom() == null ? null
                : accountingClass.effectiveFrom().toString());
        node.put("effectiveTo", accountingClass.effectiveTo() == null ? null
                : accountingClass.effectiveTo().toString());
        List<Map<String, Object>> rules = new ArrayList<>();
        for (AccountingRule rule : accountingRuleMapper.selectByClassId(accountingClass.id()).stream()
                .filter(r -> AccountingRule.STATUS_DRAFT.equals(r.status()))
                .toList()) {
            Map<String, Object> ruleNode = new LinkedHashMap<>();
            ruleNode.put("id", rule.id());
            ruleNode.put("code", rule.code());
            ruleNode.put("name", rule.name());
            ruleNode.put("filterGroup", rule.filterGroupId() == null ? null
                    : ruleDependencySnapshotService.snapshotFilterGroupTree(rule.filterGroupId()));
            ruleNode.put("displayOrder", rule.displayOrder());
            ruleNode.put("effectiveFrom", rule.effectiveFrom() == null ? null : rule.effectiveFrom().toString());
            ruleNode.put("effectiveTo", rule.effectiveTo() == null ? null : rule.effectiveTo().toString());
            List<Map<String, Object>> fields = new ArrayList<>();
            for (AccountingRuleField field : accountingRuleFieldMapper.selectByRuleId(rule.id())) {
                Map<String, Object> fieldNode = new LinkedHashMap<>();
                fieldNode.put("voucherFieldCode", field.voucherFieldCode());
                fieldNode.put("valueMethod", field.valueMethod());
                fieldNode.put("sourceField", field.sourceField());
                fieldNode.put("mappingDefId", field.mappingDefId());
                fieldNode.put("constantValue", field.constantValue());
                fieldNode.put("symbol", field.symbol());
                fieldNode.put("concatOrder", field.concatOrder());
                fields.add(fieldNode);
            }
            ruleNode.put("fields", fields);
            rules.add(ruleNode);
        }
        node.put("rules", rules);
        return node;
    }

    /** 冻结依赖：来源视图列元数据内联（执行期字段访问依据）；冲销事件内联正向事件关键属性 */
    private Map<String, Object> buildDependency(AccountingEvent event) {
        Map<String, Object> dependency = new LinkedHashMap<>();
        EventSource source = requireSource(event.eventSourceId());
        Map<String, Object> eventSource = new LinkedHashMap<>();
        eventSource.put("id", source.id());
        eventSource.put("code", source.code());
        eventSource.put("sourceMode", source.sourceMode());
        eventSource.put("targetType", source.targetType());
        eventSource.put("baseView", source.baseView());
        dependency.put("eventSource", eventSource);

        Map<String, Object> viewColumns = new LinkedHashMap<>();
        List<Map<String, Object>> columns = new ArrayList<>();
        for (ViewColumn column : targetViewWhitelistMapper.selectViewColumns(source.baseView())) {
            Map<String, Object> columnMap = new LinkedHashMap<>();
            columnMap.put("name", column.columnName());
            columnMap.put("dataType", column.dataType());
            columns.add(columnMap);
        }
        viewColumns.put(source.baseView(), columns);
        dependency.put("viewColumns", viewColumns);

        if (Boolean.TRUE.equals(event.reverseBaseOriginal()) && event.forwardEventId() != null) {
            var forward = accountingEventMapper.selectById(event.forwardEventId()).orElse(null);
            if (forward != null) {
                var forwardSource = requireSource(forward.eventSourceId());
                Map<String, Object> forwardEvent = new LinkedHashMap<>();
                forwardEvent.put("id", forward.id());
                forwardEvent.put("code", forward.code());
                forwardEvent.put("eventSourceId", forward.eventSourceId());
                forwardEvent.put("baseView", forwardSource.baseView());
                forwardEvent.put("bizNoField", forward.bizNoField());
                forwardEvent.put("accountingDateField", forward.accountingDateField());
                dependency.put("forwardEvent", forwardEvent);
            }
        }
        // 正向事件：内联分录取值引用的映射定义（头行）与值集、分类绑定的凭证表结构
        // （发布快照必须内联可执行依赖，概要设计 §5.2；运行时不回查当前最新，红线第 4 条）
        if (!Boolean.TRUE.equals(event.reverseBaseOriginal())) {
            List<Long> mappingDefIds = new ArrayList<>();
            List<Long> voucherTemplateIds = new ArrayList<>();
            for (AccountingClass accountingClass : accountingClassMapper.selectByEventId(event.id()).stream()
                    .filter(c -> AccountingClass.STATUS_DRAFT.equals(c.status()))
                    .toList()) {
                if (!voucherTemplateIds.contains(accountingClass.voucherTemplateId())) {
                    voucherTemplateIds.add(accountingClass.voucherTemplateId());
                }
                for (AccountingRule rule : accountingRuleMapper.selectByClassId(accountingClass.id())) {
                    for (AccountingRuleField field : accountingRuleFieldMapper.selectByRuleId(rule.id())) {
                        if (field.mappingDefId() != null && !mappingDefIds.contains(field.mappingDefId())) {
                            mappingDefIds.add(field.mappingDefId());
                        }
                    }
                }
            }
            if (!mappingDefIds.isEmpty()) {
                dependency.put("mappingDefs",
                        ruleDependencySnapshotService.snapshotMappingDefs(mappingDefIds));
                // 映射行引用的值集快照（valueSetId 去重升序）
                java.util.TreeSet<Long> valueSetIds = new java.util.TreeSet<>();
                for (Long mappingDefId : mappingDefIds) {
                    for (var item : mappingItemMapper.selectByMappingId(mappingDefId)) {
                        if (item.valueSetId() != null) {
                            valueSetIds.add(item.valueSetId());
                        }
                    }
                }
                if (!valueSetIds.isEmpty()) {
                    dependency.put("valueSets",
                            ruleDependencySnapshotService.snapshotValueSets(new ArrayList<>(valueSetIds)));
                }
            }
            List<Map<String, Object>> templates = new ArrayList<>();
            for (Long templateId : voucherTemplateIds) {
                templates.add(buildVoucherTemplateSnapshot(templateId));
            }
            if (!templates.isEmpty()) {
                dependency.put("voucherTemplates", templates);
            }
        }
        return dependency;
    }

    /**
     * 凭证表结构快照节点（lead 对齐格式，core-chain 包 07/10 落库与红冲共用）：
     * fields 按 display_order 升序，字段清单 field_code/field_name/field_type/required/length/
     * precision/summary_method/reversal_flag/display_order（与 V10 voucher_template_field 列对齐）。
     */
    private Map<String, Object> buildVoucherTemplateSnapshot(Long templateId) {
        var template = voucherTemplateService.get(templateId);
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", template.id());
        node.put("code", template.code());
        node.put("name", template.name());
        List<Map<String, Object>> fields = new ArrayList<>();
        for (var field : voucherTemplateService.listFields(templateId).stream()
                .sorted(java.util.Comparator.comparingInt(f -> f.displayOrder() == null ? 0 : f.displayOrder()))
                .toList()) {
            Map<String, Object> fieldNode = new LinkedHashMap<>();
            fieldNode.put("field_code", field.fieldCode());
            fieldNode.put("field_name", field.fieldName());
            fieldNode.put("field_type", field.fieldType());
            fieldNode.put("required", field.required());
            fieldNode.put("length", field.length());
            fieldNode.put("precision", field.precision());
            fieldNode.put("summary_method", field.summaryMethod());
            fieldNode.put("reversal_flag", field.reversalFlag());
            fieldNode.put("display_order", field.displayOrder());
            fields.add(fieldNode);
        }
        node.put("fields", fields);
        return node;
    }

    /** 列存在性（缺失即抛，保存路径 fail-fast） */
    private static void requireColumn(List<ViewColumn> columns, String fieldName, String label) {
        if (fieldName == null || fieldName.isBlank() || columns.stream().noneMatch(c -> c.columnName().equalsIgnoreCase(fieldName))) {
            throw BizException.badRequest("RULE_ACCOUNTING_EVENT_FIELD_NOT_IN_VIEW",
                    label + "不在来源逻辑视图列中（不手输列名，须从元数据选择）：" + fieldName);
        }
    }

    /** 列存在性（可空列：空值跳过） */
    private static void requireOptionalColumn(List<ViewColumn> columns, String fieldName, String label) {
        if (fieldName != null && !fieldName.isBlank()) {
            requireColumn(columns, fieldName, label);
        }
    }

    /** 列存在性（收集式，返回匹配列供类型相容判定） */
    private static ViewColumn requireColumnCollect(List<String> errors, List<ViewColumn> columns,
                                                   String fieldName, String label) {
        if (fieldName == null || fieldName.isBlank()) {
            errors.add(label + "不能为空");
            return null;
        }
        return columns.stream()
                .filter(c -> c.columnName().equalsIgnoreCase(fieldName))
                .findFirst()
                .orElseGet(() -> {
                    errors.add(label + "不在来源逻辑视图列中（不手输列名，须从元数据选择）：" + fieldName);
                    return null;
                });
    }

    /** 类型相容：同族即可（数值/字符/日期时间/布尔） */
    private static boolean compatible(String left, String right) {
        String l = left == null ? "" : left.toLowerCase();
        String r = right == null ? "" : right.toLowerCase();
        if (l.equals(r)) {
            return true;
        }
        return family(l).isPresent() && family(l).equals(family(r));
    }

    private static java.util.Optional<String> family(String dataType) {
        if (NUMERIC_TYPES.contains(dataType)) {
            return java.util.Optional.of("numeric");
        }
        if (CHARACTER_TYPES.contains(dataType)) {
            return java.util.Optional.of("character");
        }
        if (DATETIME_TYPES.contains(dataType)) {
            return java.util.Optional.of("datetime");
        }
        if ("boolean".equals(dataType)) {
            return java.util.Optional.of("boolean");
        }
        return java.util.Optional.empty();
    }

    private EventSource requireSource(Long eventSourceId) {
        return eventSourceMapper.selectById(eventSourceId)
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_EVENT_SOURCE_NOT_FOUND",
                        "事件来源不存在：eventSourceId=" + eventSourceId));
    }

    private AccountingEvent requireEvent(Long id) {
        return accountingEventMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("RULE_ACCOUNTING_EVENT_NOT_FOUND",
                        "会计事件不存在：id=" + id));
    }

    private SubEvent requireSubEvent(Long eventId, Long subEventId) {
        return subEventMapper.selectById(subEventId)
                .filter(s -> eventId.equals(s.accountingEventId()))
                .orElseThrow(() -> BizException.notFound("RULE_SUB_EVENT_NOT_FOUND",
                        "子事件不存在：eventId=" + eventId + ", subEventId=" + subEventId));
    }

    private static String normalizeOperator(String operator) {
        if (operator == null || operator.isBlank()) {
            return DEFAULT_OPERATOR;
        }
        return operator.trim();
    }

    private static String requestId() {
        return "internal-" + UUID.randomUUID();
    }

    private static AccountingEventResponse toResponse(AccountingEvent event, List<SubEvent> subEvents) {
        return new AccountingEventResponse(event.id(), event.code(), event.name(), event.description(),
                event.eventSourceId(), event.accountingDateField(), event.accountingStatusField(),
                event.remarkField(), event.bizNoField(), event.reverseBaseOriginal(),
                event.forwardEventId(), event.reverseKeyBField(), event.reverseKeyAField(),
                event.effectiveFrom(), event.effectiveTo(), event.status(), event.rowVersion(),
                event.createdAt(), event.updatedAt(),
                subEvents.stream().map(AccountingEventService::toSubResponse).toList());
    }

    private static SubEventResponse toSubResponse(SubEvent subEvent) {
        return new SubEventResponse(subEvent.id(), subEvent.accountingEventId(), subEvent.name(),
                subEvent.description(), subEvent.primaryKeyField(), subEvent.companyField(),
                subEvent.bizNoField(), subEvent.dateField(), subEvent.displayOrder(),
                subEvent.rowVersion(), subEvent.createdAt(), subEvent.updatedAt());
    }

    private static ReleaseResponse toReleaseResponse(Release release) {
        return new ReleaseResponse(release.releaseId(), release.configType(), release.configId(),
                release.versionNo(), release.contentJson(), release.contentHash(), release.dependencyJson(),
                release.effectiveFrom(), release.effectiveTo(), release.operator(), release.createdAt());
    }
}
