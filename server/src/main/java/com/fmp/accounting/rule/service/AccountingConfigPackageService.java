package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.api.VoucherTemplateCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldCreateRequest;
import com.fmp.accounting.masterdata.service.VoucherTemplateService;
import com.fmp.accounting.rule.api.AccountingClassCreateRequest;
import com.fmp.accounting.rule.api.AccountingConfigPackageImportRequest;
import com.fmp.accounting.rule.api.AccountingConfigPackageImportResult;
import com.fmp.accounting.rule.api.AccountingEventCreateRequest;
import com.fmp.accounting.rule.domain.AccountingEvent;
import com.fmp.accounting.rule.api.AccountingRuleFieldRequest;
import com.fmp.accounting.rule.api.AccountingRuleRequest;
import com.fmp.accounting.rule.api.EventSourceCreateRequest;
import com.fmp.accounting.rule.api.ReleaseResponse;
import com.fmp.accounting.rule.api.SubEventCreateRequest;
import com.fmp.accounting.rule.infra.AccountingEventMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * PAY_ORDER 会计侧配置包导入用例（P4-05BE）：E成交（正向事件+分类+分录规则+事件级冻结）与
 * E取消（冲销事件三属性+冻结）一次性交付（导入即冻结，导入即可执行批演示，P3 演示包先例）。
 *
 * <p>contentHash 校验：除 contentHash 外整包内容经 {@link CanonicalJson} 规范序列化（Map 键
 * 排序单源）复算 SHA-256，不一致按篡改拒绝（422，复算值入错误明细，概要设计 §5.2 配置模板
 * 导入口径）。导入可重复：以正向事件编码为整包幂等锚点——已导入时全部对象返回 SKIPPED
 * （含已冻结版本，不覆盖）；未导入时整包一个事务创建（任一步骤失败整体回滚，无残留状态）。
 *
 * <p>导入顺序：凭证表 → 事件来源 → 正向事件（子事件/分类/规则/取值行）→ 冻结正向事件
 * （事件级全链校验：必输覆盖/分类/分录）→ 冲销事件（forwardEventCode 解析正向事件 ID，
 * 三属性校验要求正向引用已冻结）→ 冻结冲销事件。一期演示包不支持筛选组（filterGroupCode
 * 须空，与 P3 演示包同口径）。
 *
 * <p>「仅演示/验收用途」：本包与黄金期望凭证集服务于 ATS-1～4 与本地演示；生产交付经
 * 正式配置流程（接口/事件/会计规则通过产品内版本冻结交付，不以直接改生产库代替）。
 */
@Service
public class AccountingConfigPackageService {

    /** 配置格式版本 */
    private static final int CONFIG_VERSION = 1;

    /** 无登录上下文时的操作人缺省值 */
    private static final String DEFAULT_OPERATOR = "system";

    private static final String STATUS_IMPORTED = "IMPORTED";
    private static final String STATUS_SKIPPED = "SKIPPED";

    private final VoucherTemplateService voucherTemplateService;
    private final EventSourceService eventSourceService;
    private final AccountingEventService accountingEventService;
    private final AccountingClassService accountingClassService;
    private final AccountingEventMapper accountingEventMapper;
    private final ObjectMapper objectMapper;

    public AccountingConfigPackageService(VoucherTemplateService voucherTemplateService,
                                          EventSourceService eventSourceService,
                                          AccountingEventService accountingEventService,
                                          AccountingClassService accountingClassService,
                                          AccountingEventMapper accountingEventMapper,
                                          ObjectMapper objectMapper) {
        this.voucherTemplateService = voucherTemplateService;
        this.eventSourceService = eventSourceService;
        this.accountingEventService = accountingEventService;
        this.accountingClassService = accountingClassService;
        this.accountingEventMapper = accountingEventMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 导入会计侧配置包：哈希复算（篡改 422）→ 版本校验 → 幂等锚点判定（正向事件已存在
     * = 整包 SKIPPED）→ 整包事务创建 → 自动冻结正向与冲销事件。
     */
    @Transactional
    public AccountingConfigPackageImportResult importPackage(
            AccountingConfigPackageImportRequest request, String operator) {
        if (request.configVersion() == null || request.configVersion() != CONFIG_VERSION) {
            throw BizException.unprocessable("RULE_PACKAGE_VERSION_UNSUPPORTED",
                    "会计配置包格式版本不支持，当前支持：v" + CONFIG_VERSION,
                    Map.of("errors", List.of(Map.of("rule", "CONFIG_VERSION_UNSUPPORTED",
                            "message", "configVersion=" + request.configVersion()))));
        }
        // 哈希复算先于存在性判断：篡改的配置包即使全部 SKIPPED 也整体拒绝（P3 先例口径）
        Map<String, Object> contentMap = objectMapper.convertValue(
                request, new TypeReference<LinkedHashMap<String, Object>>() {
                });
        contentMap.remove("contentHash");
        String recomputed = CanonicalJson.sha256Hex(CanonicalJson.serialize(contentMap));
        if (!recomputed.equals(request.contentHash())) {
            throw BizException.unprocessable("RULE_PACKAGE_HASH_MISMATCH",
                    "配置包 contentHash 与内容复算值不一致（按篡改拒绝）",
                    Map.of("errors", List.of(Map.of("rule", "HASH_MISMATCH",
                            "message", "复算值：" + recomputed))));
        }
        // 一期演示包不支持筛选组（场景命中由无条件分类承载，与 P3 演示包同口径）
        for (var cls : request.positiveEvent().classes() == null
                ? List.<AccountingConfigPackageImportRequest.EventSection.ClassSection>of()
                : request.positiveEvent().classes()) {
            if (cls.filterGroupCode() != null && !cls.filterGroupCode().isBlank()) {
                throw BizException.unprocessable("RULE_PACKAGE_FILTER_GROUP_UNSUPPORTED",
                        "一期演示配置包不支持场景筛选组（filterGroupCode 须为空）：" + cls.filterGroupCode(),
                        Map.of("errors", List.of(Map.of("rule", "FILTER_GROUP_UNSUPPORTED",
                                "message", "filterGroupCode=" + cls.filterGroupCode()))));
            }
        }

        String op = operator == null || operator.isBlank() ? DEFAULT_OPERATOR : operator.trim();
        List<AccountingConfigPackageImportResult.ObjectResult> objects = new ArrayList<>();

        // 幂等锚点：正向事件已存在 = 整包已导入，全部 SKIPPED 不覆盖（含已冻结版本）
        var existingPositive = accountingEventMapper.selectByCode(request.positiveEvent().code());
        if (existingPositive.isPresent()) {
            skipAll(request, objects, existingPositive.get().id());
            return new AccountingConfigPackageImportResult(objects,
                    existingPositive.get().id(),
                    accountingEventMapper.selectByCode(request.reverseEvent().code())
                            .map(AccountingEvent::id).orElse(null));
        }

        // 1) 凭证表（分类绑定）；生效期与事件对齐（不用 now()，红线 8 确定性）
        LocalDate packageEffectiveFrom = LocalDate.parse(request.positiveEvent().effectiveFrom());
        Long voucherTemplateId = voucherTemplateService.create(new VoucherTemplateCreateRequest(
                request.voucherTemplate().code(), request.voucherTemplate().name(),
                request.voucherTemplate().description(), packageEffectiveFrom, null,
                "pkg-" + UUID.randomUUID())).id();
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("voucher_template",
                request.voucherTemplate().code(), STATUS_IMPORTED,
                "凭证表已导入：" + request.voucherTemplate().code()));
        for (var field : request.voucherTemplate().fields()) {
            voucherTemplateService.addField(voucherTemplateId, new VoucherTemplateFieldCreateRequest(
                    field.fieldCode(), field.fieldName(), field.fieldType(),
                    Boolean.TRUE.equals(field.required()), field.length(), field.precision(),
                    field.summaryMethod(), Boolean.TRUE.equals(field.reversalFlag()),
                    field.displayOrder() == null ? 0 : field.displayOrder()));
        }

        // 2) 事件来源（正向：模式一目标表；冲销：B 表视图——双来源，ADR-0006 双表双事件）
        Long eventSourceId = eventSourceService.create(new EventSourceCreateRequest(
                request.eventSource().code(), request.eventSource().name(),
                request.eventSource().description(), request.eventSource().sourceMode(),
                request.eventSource().targetType(), request.eventSource().baseView(),
                null, null, "pkg-" + UUID.randomUUID())).id();
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("event_source",
                request.eventSource().code(), STATUS_IMPORTED,
                "事件来源已导入：" + request.eventSource().code()));
        Long reverseEventSourceId = eventSourceService.create(new EventSourceCreateRequest(
                request.reverseEventSource().code(), request.reverseEventSource().name(),
                request.reverseEventSource().description(), request.reverseEventSource().sourceMode(),
                request.reverseEventSource().targetType(), request.reverseEventSource().baseView(),
                null, null, "pkg-" + UUID.randomUUID())).id();
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("event_source",
                request.reverseEventSource().code(), STATUS_IMPORTED,
                "冲销事件来源已导入：" + request.reverseEventSource().code()));

        // 3) 正向事件（子事件/分类/规则/取值行）+ 事件级冻结
        Long positiveEventId = importEvent(request.positiveEvent(), eventSourceId,
                voucherTemplateId, null, objects);
        ReleaseResponse positiveFrozen = accountingEventService.freeze(positiveEventId, op);
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("accounting_event",
                request.positiveEvent().code(), STATUS_IMPORTED,
                "事件级冻结完成（releaseId=" + positiveFrozen.releaseId() + "）："
                        + request.positiveEvent().code()));

        // 4) 冲销事件（forwardEventCode → 已冻结正向事件 ID；三属性校验）+ 冻结
        var forwardEvent = accountingEventMapper.selectByCode(request.reverseEvent().forwardEventCode())
                .orElseThrow(() -> BizException.unprocessable("RULE_PACKAGE_FORWARD_EVENT_NOT_FOUND",
                        "冲销事件引用的正向事件不存在（须先导入并冻结）："
                                + request.reverseEvent().forwardEventCode(), null));
        Long reverseEventId = importEvent(request.reverseEvent(), reverseEventSourceId,
                voucherTemplateId, forwardEvent.id(), objects);
        ReleaseResponse reverseFrozen = accountingEventService.freeze(reverseEventId, op);
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("accounting_event",
                request.reverseEvent().code(), STATUS_IMPORTED,
                "冲销事件冻结完成（releaseId=" + reverseFrozen.releaseId() + "）："
                        + request.reverseEvent().code()));

        return new AccountingConfigPackageImportResult(objects, positiveEventId, reverseEventId);
    }

    /**
     * 事件导入：头 + 子事件；正向事件连带分类/规则/取值行（冲销事件 classes 须空——
     * 服务层守卫，见下方校验）。
     */
    private Long importEvent(AccountingConfigPackageImportRequest.EventSection section,
                             Long eventSourceId, Long voucherTemplateId, Long forwardEventId,
                             List<AccountingConfigPackageImportResult.ObjectResult> objects) {
        Long eventId = accountingEventService.create(new AccountingEventCreateRequest(
                section.code(), section.name(), section.description(), eventSourceId,
                section.accountingDateField(), section.accountingStatusField(), section.remarkField(),
                section.bizNoField(), section.reverseBaseOriginal(), forwardEventId,
                section.reverseKeyBField(), section.reverseKeyAField(),
                LocalDate.parse(section.effectiveFrom()),
                section.effectiveTo() == null ? null : LocalDate.parse(section.effectiveTo()),
                "pkg-" + UUID.randomUUID())).id();
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("accounting_event",
                section.code(), STATUS_IMPORTED, "会计事件已导入：" + section.code()));
        for (var sub : section.subEvents()) {
            accountingEventService.addSubEvent(eventId, new SubEventCreateRequest(
                    sub.name(), sub.description(), sub.primaryKeyField(), sub.companyField(),
                    sub.bizNoField(), sub.dateField(),
                    sub.displayOrder() == null ? 0 : sub.displayOrder()));
        }
        if (Boolean.TRUE.equals(section.reverseBaseOriginal())
                && section.classes() != null && !section.classes().isEmpty()) {
            throw BizException.unprocessable("RULE_PACKAGE_REVERSE_EVENT_CLASSES_NOT_ALLOWED",
                    "冲销事件不配置分类与分录规则（凭三属性执行复制取反）：" + section.code(),
                    Map.of("errors", List.of(Map.of("rule", "REVERSE_EVENT_CLASSES_NOT_ALLOWED",
                            "message", "冲销事件 classes 须为空：" + section.code()))));
        }
        if (!Boolean.TRUE.equals(section.reverseBaseOriginal())) {
            // 正向事件：分类（一借一贷场景，一期单分类无条件命中唯一）+ 规则 + 取值行
            for (var cls : section.classes()) {
                Long classId = accountingClassService.create(new AccountingClassCreateRequest(
                        cls.code(), cls.name(), cls.description(), eventId,
                        firstSubEventId(eventId), voucherTemplateId, null,
                        LocalDate.parse(section.effectiveFrom()),
                        section.effectiveTo() == null ? null : LocalDate.parse(section.effectiveTo()),
                        "pkg-" + UUID.randomUUID())).id();
                objects.add(new AccountingConfigPackageImportResult.ObjectResult("accounting_class",
                        cls.code(), STATUS_IMPORTED, "会计分类已导入：" + cls.code()));
                for (var rule : cls.rules()) {
                    Long ruleId = accountingClassService.addRule(classId, new AccountingRuleRequest(
                            rule.code(), rule.name(), rule.description(), null, rule.displayOrder(),
                            LocalDate.parse(section.effectiveFrom()),
                            section.effectiveTo() == null ? null : LocalDate.parse(section.effectiveTo()),
                            "pkg-" + UUID.randomUUID())).id();
                    objects.add(new AccountingConfigPackageImportResult.ObjectResult("accounting_rule",
                            rule.code(), STATUS_IMPORTED, "分录规则已导入：" + rule.code()));
                    for (var field : rule.fields()) {
                        accountingClassService.addFieldLine(classId, ruleId,
                                new AccountingRuleFieldRequest(field.voucherFieldCode(),
                                        field.valueMethod(), field.sourceField(), null,
                                        field.constantValue(),
                                        field.symbol() == null ? "+1" : field.symbol(),
                                        field.concatOrder() == null ? 0 : field.concatOrder()));
                    }
                }
            }
        }
        return eventId;
    }

    /** 整包幂等：全部对象 SKIPPED（编码已存在，不覆盖含已冻结版本） */
    private void skipAll(AccountingConfigPackageImportRequest request,
                         List<AccountingConfigPackageImportResult.ObjectResult> objects, Long positiveId) {
        String skip = "编码已存在，跳过不覆盖（含已冻结版本）";
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("voucher_template",
                request.voucherTemplate().code(), STATUS_SKIPPED, skip));
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("event_source",
                request.eventSource().code(), STATUS_SKIPPED, skip));
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("event_source",
                request.reverseEventSource().code(), STATUS_SKIPPED, skip));
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("accounting_event",
                request.positiveEvent().code(), STATUS_SKIPPED, skip));
        if (request.positiveEvent().classes() != null) {
            for (var cls : request.positiveEvent().classes()) {
                objects.add(new AccountingConfigPackageImportResult.ObjectResult("accounting_class",
                        cls.code(), STATUS_SKIPPED, skip));
                for (var rule : cls.rules()) {
                    objects.add(new AccountingConfigPackageImportResult.ObjectResult("accounting_rule",
                            rule.code(), STATUS_SKIPPED, skip));
                }
            }
        }
        objects.add(new AccountingConfigPackageImportResult.ObjectResult("accounting_event",
                request.reverseEvent().code(), STATUS_SKIPPED, skip));
    }

    private Long firstSubEventId(Long eventId) {
        var subEvents = accountingEventService.get(eventId).subEvents();
        if (subEvents.isEmpty()) {
            throw BizException.unprocessable("RULE_PACKAGE_SUB_EVENT_REQUIRED",
                    "事件级冻结需要至少一个子事件", null);
        }
        return subEvents.get(0).id();
    }
}
