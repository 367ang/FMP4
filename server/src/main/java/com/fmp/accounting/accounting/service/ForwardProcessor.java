package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.domain.AccountingAttempt;
import com.fmp.accounting.accounting.domain.AccountingEventSnapshot;
import com.fmp.accounting.accounting.domain.BatchParams;
import com.fmp.accounting.accounting.infra.AccountingAttemptMapper;
import com.fmp.accounting.accounting.infra.ReleaseSnapshotMapper;
import com.fmp.accounting.accounting.infra.TargetRecordSelectionMapper;
import com.fmp.accounting.masterdata.domain.Subject;
import com.fmp.accounting.masterdata.service.SubjectReadService;
import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.VoucherFamily;
import com.fmp.accounting.posting.domain.VoucherTemplateSnapshot;
import com.fmp.accounting.posting.service.ProjectionService;
import com.fmp.accounting.posting.service.VoucherPostingService;
import com.fmp.accounting.posting.domain.PostingResult;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.accounting.domain.FilterTreeFlattener;
import com.fmp.accounting.rule.domain.FilterEvaluator;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.service.FilterFieldMetaReadService;
import com.fmp.accounting.rule.service.MappingExecutor;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.batch.BatchItemResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 正向事件处理路径（P4-06；概要设计 §6.2 运行时，§5.3 分录规则执行）。
 *
 * <p>单记录短事务（失败隔离，与冲销路径同款）：分类匹配（条件组 AST 经 {@link FilterEvaluator}，
 * 零命中/多命中即失败不取第一条）→ 分录取值（SOURCE_FIELD/MAPPING/CONSTANT，多行同字段按
 * concatOrder 拼接、symbol 取相反数）→ 必输/类型/长度/精度/科目有效校验 → 经唯一写路径落库
 * → 同事务投影 APPLY → 目标记录 CAS GENERATED。
 *
 * <p>凭证表字段 → 分录要素保留字段口径（lead 2026-11-22 裁决，概要设计 §5.3 同步登记）：
 * <ol>
 *   <li>DIRECTION → line.direction（DR→DEBIT/CR→CREDIT；缺失或非法 → GENERATED_ERROR）；</li>
 *   <li>SUBJECT → 科目编码查主数据（须存在+末级+生效，否则 GENERATED_ERROR）；</li>
 *   <li>summaryMethod=SUM 的 DECIMAL/NUMBER 字段 → 分录金额：计算值非零，entry_line.amount
 *       落绝对值、方向由 DIRECTION 承载（红线 1 普通凭证恒正）；attrs 保留计算原值含符号；</li>
 *   <li>SUMMARY → 凭证头摘要（取首行值）；</li>
 *   <li>其余字段 → 分录 attrs（键 = field_code，值一律字符串，红线 1）；</li>
 *   <li>projection 维度值 = SUM 字段借方行绝对值合计。</li>
 * </ol>
 * 校验失败仅置 GENERATED_ERROR + 完整 remark + attempt，不写凭证与投影（事务内先校验后落库）。
 */
@Service
public class ForwardProcessor {

    /** 保留字段编码：借贷方向（口径 ①） */
    private static final String FIELD_DIRECTION = "DIRECTION";

    /** 保留字段编码：科目编码（口径 ②） */
    private static final String FIELD_SUBJECT = "SUBJECT";

    /** 保留字段编码：凭证摘要（口径 ④） */
    private static final String FIELD_SUMMARY = "SUMMARY";

    /** 取值符号：取相反数 */
    private static final String SYMBOL_NEGATE = "-1";

    /** 一期单账套记账币种缺省（entry_line.currency 非空约束；来源行 currency 为空时兜底） */
    private static final String DEFAULT_CURRENCY = "CNY";

    private final TargetRecordSelectionMapper selectionMapper;
    private final AccountingAttemptMapper attemptMapper;
    private final ReleaseSnapshotMapper releaseSnapshotMapper;
    private final FilterFieldMetaReadService filterFieldMetaReadService;
    private final SubjectReadService subjectReadService;
    private final VoucherPostingService voucherPostingService;
    private final ProjectionService projectionService;

    public ForwardProcessor(TargetRecordSelectionMapper selectionMapper,
                            AccountingAttemptMapper attemptMapper,
                            ReleaseSnapshotMapper releaseSnapshotMapper,
                            FilterFieldMetaReadService filterFieldMetaReadService,
                            SubjectReadService subjectReadService,
                            VoucherPostingService voucherPostingService,
                            ProjectionService projectionService) {
        this.selectionMapper = selectionMapper;
        this.attemptMapper = attemptMapper;
        this.releaseSnapshotMapper = releaseSnapshotMapper;
        this.filterFieldMetaReadService = filterFieldMetaReadService;
        this.subjectReadService = subjectReadService;
        this.voucherPostingService = voucherPostingService;
        this.projectionService = projectionService;
    }

    /**
     * 处理一条正向目标记录（事务方法；异常穿出即整体回滚，B 保持 NEW 可重跑）。
     */
    @Transactional
    public BatchItemResult process(long batchId, BatchParams params, long targetRecordId) {
        Map<String, Object> status = selectionMapper.selectRecordStatus(targetRecordId);
        if (status == null) {
            appendAttempt(batchId, params, targetRecordId, AccountingAttempt.FAILED,
                    "目标记录不存在：" + targetRecordId, null);
            return BatchItemResult.fail("目标记录不存在：" + targetRecordId);
        }
        int rowVersion = ((Number) status.get("row_version")).intValue();

        AccountingEventSnapshot snapshot = loadSnapshot(params.releaseId());
        String failure = validateAndPost(batchId, params, targetRecordId, rowVersion, snapshot);
        if (failure != null) {
            // 确定性校验失败：B 置 GENERATED_ERROR + 完整 remark（可重试自愈），不写凭证与投影
            if (selectionMapper.markGeneratedError(targetRecordId, batchId, rowVersion, failure) == 0) {
                throw new IllegalStateException("目标记录状态并发变化，本条失败待重跑：" + targetRecordId);
            }
            appendAttempt(batchId, params, targetRecordId, AccountingAttempt.FAILED, failure, null);
            return BatchItemResult.fail(failure);
        }
        return BatchItemResult.ok("入账完成");
    }

    // ------------------------------------------------------------- 校验与落库

    /**
     * 校验 + 落账全链。返回 null 表示成功（已落库并联动）；非 null 为确定性失败原因。
     * 校验全部先于落库执行，失败路径不产生任何凭证/投影写入（同事务回滚语义保底）。
     */
    private String validateAndPost(long batchId, BatchParams params, long targetRecordId,
                                   int rowVersion, AccountingEventSnapshot snapshot) {
        if (snapshot.classes().isEmpty()) {
            return "会计事件快照缺少分类清单（非冲销事件须配置分类）：release=" + params.releaseId();
        }
        Map<String, Object> row = loadRow(snapshot, targetRecordId);

        // 分类匹配：零命中/多命中即失败，不取第一条（概要设计 §5.3）
        List<AccountingEventSnapshot.ClassNode> matched = new ArrayList<>();
        List<FilterFieldMeta> metas = filterFieldMetaReadService.listAll();
        for (AccountingEventSnapshot.ClassNode classNode : snapshot.classes()) {
            if (matches(classNode.filterGroupTree(), metas, row)) {
                matched.add(classNode);
            }
        }
        if (matched.isEmpty()) {
            return "会计分类零命中（release=" + params.releaseId() + "，biz_no=" + statusBizNo(row)
                    + "）——不取第一条，需核对分类条件";
        }
        if (matched.size() > 1) {
            return "会计分类命中多条（" + matched.size() + " 条，release=" + params.releaseId()
                    + "）——需核对分类条件唯一性";
        }
        AccountingEventSnapshot.ClassNode classNode = matched.get(0);

        // 凭证表结构快照（attrs 校验与取值范围依据，红线 4 固定版本）
        List<Map<String, Object>> templateFields = snapshot.templatesById().get(classNode.voucherTemplateId());
        if (templateFields == null || templateFields.isEmpty()) {
            return "凭证表结构快照缺失（voucherTemplateId=" + classNode.voucherTemplateId()
                    + "，release=" + params.releaseId() + "）";
        }
        List<VoucherTemplateSnapshot> template = VoucherTemplateSnapshot.parse(templateFields);

        // 分录取值：规则即分录行（displayOrder 升序），规则级筛选收窄
        List<Map<String, String>> ruleValues = new ArrayList<>();
        List<AccountingEventSnapshot.RuleNode> rules = classNode.rules().stream()
                .sorted(Comparator.comparingInt(r -> r.displayOrder() == null ? 0 : r.displayOrder()))
                .toList();
        for (AccountingEventSnapshot.RuleNode rule : rules) {
            if (!matches(rule.filterGroupTree(), metas, row)) {
                continue;
            }
            ValueOutcome outcome = computeFields(rule, snapshot, row);
            if (outcome.failure() != null) {
                return outcome.failure();
            }
            ruleValues.add(outcome.values());
        }
        if (ruleValues.isEmpty()) {
            return "分录规则清单为空（分类 " + classNode.voucherTemplateId() + "）——无可用分录行";
        }

        // 行要素解析（口径 ①②③）与模板校验
        List<EntryLineDraft> lines = new ArrayList<>();
        String headSummary = null;
        for (Map<String, String> values : ruleValues) {
            String failure = buildLine(values, template, snapshot, row, targetRecordId, params.releaseId(), lines);
            if (failure != null) {
                return failure;
            }
            if (headSummary == null && values.get(FIELD_SUMMARY) != null && !values.get(FIELD_SUMMARY).isBlank()) {
                headSummary = values.get(FIELD_SUMMARY);
            }
        }
        if (headSummary == null || headSummary.isBlank()) {
            headSummary = row.get(snapshot.bizNoField()) == null ? "自动生成"
                    : row.get(snapshot.bizNoField()).toString();
        }

        // 借贷平衡由 posting 落库服务校验（应用层）；不平时 BizException 在落库前抛出，无凭证写入
        LocalDate accountingDate = accountingDateOf(row, snapshot);
        if (accountingDate == null) {
            return "入账日期字段为空（字段 " + snapshot.accountingDateField() + "）——无法落账";
        }
        PostingResult posted;
        try {
            posted = voucherPostingService.post(new VoucherDraft(
                    SourceType.SYSTEM, VoucherFamily.SYS,
                    com.fmp.accounting.posting.domain.EntryKind.NORMAL,
                    accountingDate, headSummary,
                    null, targetRecordId, params.eventId(), params.releaseId(), batchId,
                    template, "batch-worker", lines));
        } catch (BizException e) {
            return "凭证落库校验失败：" + e.getCode() + " " + e.getMessage();
        }

        // 同事务投影 APPLY（红线 3）：维度值 = SUM 字段借方行绝对值合计（口径 ⑥）
        projectionService.apply(posted.voucherId(), dimensionValues(template, lines));

        // 目标 CAS：NEW → GENERATED + batch_id（红线 5）
        if (selectionMapper.markGenerated(targetRecordId, batchId, rowVersion) == 0) {
            throw new IllegalStateException("目标记录已被并发处理，本条回滚待重跑：" + targetRecordId);
        }
        appendAttempt(batchId, params, targetRecordId, AccountingAttempt.SUCCEEDED,
                "凭证 " + posted.voucherNo(), posted.voucherId());
        return null;
    }

    // ------------------------------------------------------------- 取值与校验

    /** 取值通道结果：failure 非空为确定性失败原因（不抛异常，逐条失败隔离） */
    private record ValueOutcome(Map<String, String> values, String failure) {
    }

    /**
     * 单规则取值行求值：voucherFieldCode 分组、concatOrder 升序拼接、symbol 取相反数。
     */
    private ValueOutcome computeFields(AccountingEventSnapshot.RuleNode rule,
                                       AccountingEventSnapshot snapshot,
                                       Map<String, Object> row) {
        Map<Integer, List<Map<String, Object>>> byField = new TreeMap<>();
        for (Map<String, Object> field : rule.fields()) {
            Integer concatOrder = field.get("concatOrder") == null ? 0
                    : ((Number) field.get("concatOrder")).intValue();
            byField.computeIfAbsent(concatOrder, k -> new ArrayList<>()).add(field);
        }

        Map<String, String> values = new LinkedHashMap<>();
        for (List<Map<String, Object>> fieldsInOrder : byField.values()) {
            for (Map<String, Object> field : fieldsInOrder) {
                String code = (String) field.get("voucherFieldCode");
                String method = (String) field.get("valueMethod");
                String value;
                switch (method == null ? "" : method) {
                    case "SOURCE_FIELD" -> {
                        Object raw = row.get((String) field.get("sourceField"));
                        if (raw == null || raw.toString().isBlank()) {
                            return new ValueOutcome(null, "来源列值为空（字段 " + code + "，列 "
                                    + field.get("sourceField") + "）——无法完成分录取值");
                        }
                        value = raw.toString();
                    }
                    case "MAPPING" -> {
                        Long mappingDefId = field.get("mappingDefId") == null
                                ? null : ((Number) field.get("mappingDefId")).longValue();
                        ValueOutcome mapped = executeMapping(mappingDefId, snapshot, row);
                        if (mapped.failure() != null) {
                            return mapped;
                        }
                        value = mapped.values().get(code);
                    }
                    case "CONSTANT" -> value = (String) field.get("constantValue");
                    default -> {
                        return new ValueOutcome(null, "取值方式非法（字段 " + code + "，valueMethod=" + method + "）");
                    }
                }
                if (value == null) {
                    value = "";
                }
                // 符号：-1 逐段取反（数值字段，红线 1 十进制字符串运算）。该语义是配置侧预览
                // （rule.AccountingClassService.buildVoucherDraft）的运行期权威实现——两处必须
                // 保持一致（预览通过即代表运行结果，ADR-0008「配套守卫」），改一处须同步另一处。
                String symbol = (String) field.get("symbol");
                if (SYMBOL_NEGATE.equals(symbol) && !value.isBlank()) {
                    try {
                        value = new BigDecimal(value).negate().toPlainString();
                    } catch (NumberFormatException e) {
                        return new ValueOutcome(null, "数值字段取值非数字（字段 " + code + "，值 " + value + "）");
                    }
                }
                values.merge(code, value, (a, b) -> a + b);
            }
        }
        return new ValueOutcome(values, null);
    }

    /**
     * 映射定义求值（快照内联，运行时不回查草稿表，红线 4；MappingExecutor 单源实现）。
     */
    @SuppressWarnings("unchecked")
    private ValueOutcome executeMapping(Long mappingDefId, AccountingEventSnapshot snapshot,
                                        Map<String, Object> row) {
        List<Map<String, Object>> defs = snapshot.mappingDefs();
        Map<String, Object> def = defs.stream()
                .filter(d -> mappingDefId.equals(((Number) d.get("id")).longValue()))
                .findFirst()
                .orElse(null);
        if (def == null) {
            return new ValueOutcome(null, "映射定义快照缺失（mappingDefId=" + mappingDefId + "）");
        }
        List<Map<String, Object>> items = def.get("items") == null
                ? List.of() : (List<Map<String, Object>>) def.get("items");
        List<MappingExecutor.MappingItemSnapshot> itemSnapshots = new ArrayList<>();
        for (Map<String, Object> item : items) {
            itemSnapshots.add(new MappingExecutor.MappingItemSnapshot(
                    (String) item.get("targetField"),
                    (String) item.get("valueMethod"),
                    (String) item.get("sourceField"),
                    (String) item.get("constantValue"),
                    item.get("valueSetId") == null ? null : ((Number) item.get("valueSetId")).longValue(),
                    item.get("concatOrder") == null ? null : ((Number) item.get("concatOrder")).intValue()));
        }
        MappingExecutor.MappingResult result =
                MappingExecutor.execute(itemSnapshots, row, snapshot.valueSetItemLabels());
        if (result.hasErrors()) {
            return new ValueOutcome(null, "映射取值失败（mappingDefId=" + mappingDefId + "）："
                    + result.errors().get(0).message());
        }
        return new ValueOutcome(result.values(), null);
    }

    /**
     * 行要素解析（口径 ①②③④⑤）与模板必输/类型/长度/精度校验，产出一条分录草稿。
     */
    private String buildLine(Map<String, String> values, List<VoucherTemplateSnapshot> template,
                             AccountingEventSnapshot snapshot, Map<String, Object> row,
                             long targetRecordId, Long ruleReleaseId, List<EntryLineDraft> lines) {
        // 模板字段校验：必输/类型/长度/精度（红线 1 十进制字符串）
        for (VoucherTemplateSnapshot field : template) {
            String value = values.get(field.fieldCode());
            if (Boolean.TRUE.equals(field.required()) && (value == null || value.isBlank())) {
                return "必输字段缺失（字段 " + field.fieldCode() + "）";
            }
            if (value == null || value.isBlank()) {
                continue;
            }
            String type = field.fieldType() == null ? "CHAR" : field.fieldType();
            switch (type) {
                case "DECIMAL", "NUMBER" -> {
                    BigDecimal number;
                    try {
                        number = new BigDecimal(value);
                    } catch (NumberFormatException e) {
                        return "数值字段取值非数字（字段 " + field.fieldCode() + "，值 " + value + "）";
                    }
                    if (field.precision() != null && number.scale() > field.precision()) {
                        return "金额精度超限（字段 " + field.fieldCode() + "，值 " + value
                                + "，允许 " + field.precision() + " 位小数）";
                    }
                }
                case "DATE" -> {
                    try {
                        LocalDate.parse(value);
                    } catch (Exception e) {
                        return "日期字段格式非法（字段 " + field.fieldCode() + "，值 " + value + "）";
                    }
                }
                default -> {
                    if (field.length() != null && value.length() > field.length()) {
                        return "字段超长（字段 " + field.fieldCode() + "，长度 " + value.length()
                                + " > " + field.length() + "）";
                    }
                }
            }
        }

        // 口径 ①：借贷方向
        String directionValue = values.get(FIELD_DIRECTION);
        Direction direction = switch (directionValue == null ? "" : directionValue.trim().toUpperCase()) {
            case "DR", "DEBIT" -> Direction.DEBIT;
            case "CR", "CREDIT" -> Direction.CREDIT;
            default -> null;
        };
        if (direction == null) {
            return "借贷方向字段缺失或非法（字段 " + FIELD_DIRECTION + "，值 " + directionValue + "）";
        }

        // 口径 ②：科目编码 → 主数据解析（存在 + 末级 + 生效）
        String subjectCode = values.get(FIELD_SUBJECT);
        Subject subject = subjectReadService.findByCode(subjectCode).orElse(null);
        if (subject == null) {
            return "科目不存在（编码 " + subjectCode + "）";
        }
        LocalDate accountingDate = accountingDateOf(row, snapshot);
        // 科目有效期按凭证会计日期判定（红线 8：账务计算禁止 now()，日期由批次显式传入）
        boolean effective = "FROZEN".equals(subject.status())
                && !accountingDate.isBefore(subject.effectiveFrom() == null ? LocalDate.MIN : subject.effectiveFrom())
                && (subject.effectiveTo() == null || accountingDate.isBefore(subject.effectiveTo()));
        if (subject.level() == null || subject.level() != 3) {
            return "科目非末级（编码 " + subjectCode + "，级别 " + subject.level() + "）——分录只落末级科目";
        }
        if (!effective) {
            return "科目未生效（编码 " + subjectCode + "，状态 " + subject.status() + "）";
        }

        // 口径 ③：金额字段（SUM DECIMAL/NUMBER）计算值非零，落绝对值、方向承载符号
        BigDecimal amount = null;
        String currency = row.get("currency") == null || row.get("currency").toString().isBlank()
                ? DEFAULT_CURRENCY : row.get("currency").toString();
        for (VoucherTemplateSnapshot field : template) {
            boolean summaryField = "SUM".equals(field.summaryMethod())
                    && ("DECIMAL".equals(field.fieldType()) || "NUMBER".equals(field.fieldType()));
            if (!summaryField) {
                continue;
            }
            String value = values.get(field.fieldCode());
            if (value == null || value.isBlank()) {
                return "金额字段取值为空（字段 " + field.fieldCode() + "）";
            }
            BigDecimal computed;
            try {
                computed = new BigDecimal(value);
            } catch (NumberFormatException e) {
                return "数值字段取值非数字（字段 " + field.fieldCode() + "，值 " + value + "）";
            }
            if (computed.compareTo(BigDecimal.ZERO) == 0) {
                return "分录金额为零（字段 " + field.fieldCode() + "）——无借贷意义";
            }
            amount = computed.abs();
            break;
        }
        if (amount == null) {
            return "凭证表缺少金额字段（summaryMethod=SUM 的 DECIMAL/NUMBER 字段）";
        }

        // 系统分录来源完整（§7.6-5，数据库触发器兜底）：必须关联目标记录与规则快照
        lines.add(new EntryLineDraft(subject.id(), subject.code(), subject.name(), direction,
                amount, currency, targetRecordId, ruleReleaseId, values.isEmpty() ? null : values));
        return null;
    }

    /**
     * 投影维度值（口径 ⑥）：SUM 字段 → 借方行绝对值合计（十进制字符串）。
     */
    private Map<String, String> dimensionValues(List<VoucherTemplateSnapshot> template,
                                                List<EntryLineDraft> lines) {
        Map<String, String> dimension = new LinkedHashMap<>();
        for (VoucherTemplateSnapshot field : template) {
            boolean summaryField = "SUM".equals(field.summaryMethod())
                    && ("DECIMAL".equals(field.fieldType()) || "NUMBER".equals(field.fieldType()));
            if (!summaryField) {
                continue;
            }
            BigDecimal total = BigDecimal.ZERO;
            for (EntryLineDraft line : lines) {
                if (line.direction() == Direction.DEBIT) {
                    total = total.add(line.amount());
                }
            }
            dimension.put(field.fieldCode(), total.toPlainString());
        }
        return dimension;
    }

    // ------------------------------------------------------------- 辅助

    private boolean matches(Map<String, Object> filterGroupTree, List<FilterFieldMeta> metas,
                            Map<String, Object> row) {
        if (filterGroupTree == null) {
            return true;
        }
        var tree = FilterTreeFlattener.flatten(filterGroupTree);
        return FilterEvaluator.evaluate(tree.root(), tree.groups(), tree.conditions(), metas, row);
    }

    private Map<String, Object> loadRow(AccountingEventSnapshot snapshot, long targetRecordId) {
        String baseView = snapshot.baseView();
        if (baseView == null || !baseView.matches("^[a-z_][a-z0-9_]*$")) {
            throw BizException.unprocessable("ACC_SELECTION_VIEW_REJECTED",
                    "事件快照来源视图标识非法（baseView=" + baseView + "）", Map.of("baseView", baseView == null ? "null" : baseView));
        }
        Map<String, Object> row = selectionMapper.selectRecordRow(baseView, targetRecordId);
        if (row == null) {
            throw new IllegalStateException("目标记录在来源视图中不存在（" + baseView + "，id=" + targetRecordId + "）");
        }
        return row;
    }

    private AccountingEventSnapshot loadSnapshot(Long releaseId) {
        String content = releaseSnapshotMapper.selectContentJson(releaseId);
        String dependency = releaseSnapshotMapper.selectDependencyJson(releaseId);
        if (content == null || content.isBlank()) {
            throw BizException.notFound("ACC_RELEASE_NOT_FOUND", "规则发布快照不存在：" + releaseId);
        }
        return AccountingEventSnapshot.parse(content, dependency);
    }

    private LocalDate accountingDateOf(Map<String, Object> row, AccountingEventSnapshot snapshot) {
        Object raw = row.get(snapshot.accountingDateField());
        if (raw == null) {
            return null;
        }
        if (raw instanceof LocalDate localDate) {
            return localDate;
        }
        if (raw instanceof java.sql.Date date) {
            return date.toLocalDate();
        }
        return LocalDate.parse(raw.toString());
    }

    private String statusBizNo(Map<String, Object> row) {
        Object bizNo = row.get("biz_no");
        return bizNo == null ? "null" : bizNo.toString();
    }

    private void appendAttempt(long batchId, BatchParams params, long targetRecordId,
                               String status, String remark, Long voucherId) {
        attemptMapper.insert(new AccountingAttempt(
                null, batchId, targetRecordId, params.releaseId(), status, remark, voucherId, null));
    }
}
