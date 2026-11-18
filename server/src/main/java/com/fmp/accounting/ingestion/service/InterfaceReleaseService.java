package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.api.InterfaceVersionResponse;
import com.fmp.accounting.ingestion.domain.InterfaceDef;
import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import com.fmp.accounting.ingestion.domain.InterfaceVersion;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceFieldDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceVersionMapper;
import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.service.ValueSetReadService;
import com.fmp.accounting.rule.service.ReleaseSnapshotService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 接口发布用例（P3-07）：发布生成不可变版本 + 解冻回草稿 + 停用 + 版本查询。
 *
 * <p>状态机复用 rule 模块 ConfigStatus 字符串值（概要设计 §5.2）：{@code FROZEN} 语义为
 * 「已发布」，不另建状态机。发布 {@code DRAFT→FROZEN}；解冻 {@code FROZEN→DRAFT} 且
 * {@code DISABLED→DRAFT}（停用接口重新编辑的唯一路径）；停用 {@code FROZEN→DISABLED}。
 * 所有状态迁移均走前置状态 + {@code row_version} 条件更新（CAS，账务红线第 5 条），
 * 影响行数为 0 → 409；解冻为原地迁移，不新建行，历史内容由发布快照保留。
 *
 * <p>发布事务内完成：发布前全量校验（422 + {@code details.errors} 结构化明细）→
 * 构建 content_json/dependency_json（CanonicalJson 单源序列化）→ CAS 迁移状态 →
 * 写 {@code interface_version}（version_no 取 max+1，(interface_id, version_no) 唯一索引兜底并发）→
 * 经 rule 模块通用快照服务 {@link ReleaseSnapshotService} 以 {@code config_type='interface_def'}
 * 写 {@code rule_release} 跨模块不可变快照（内容与 interface_version 一致，值集依赖固定版本）。
 * 旧版本行永久保留；普通更新路径不得修改冻结内容（requireDraftForUpdate 保持）。
 */
@Service
public class InterfaceReleaseService {

    /** 配置状态（复用 rule 模块 ConfigStatus 字符串值，与 interface_def.status 存储一致） */
    private static final String DRAFT = "DRAFT";
    private static final String FROZEN = "FROZEN";
    private static final String DISABLED = "DISABLED";

    /** 跨模块发布快照的配置类型（rule_release.config_type，ingestion/README 表所有权已预留） */
    public static final String SNAPSHOT_CONFIG_TYPE = "interface_def";

    /** 无登录上下文时的操作人缺省值（与 rule 发布快照口径一致） */
    private static final String DEFAULT_OPERATOR = "system";

    private final InterfaceDefMapper interfaceDefMapper;
    private final InterfaceFieldDefMapper interfaceFieldDefMapper;
    private final InterfaceVersionMapper interfaceVersionMapper;
    private final ReleaseSnapshotService releaseSnapshotService;
    private final ValueSetReadService valueSetReadService;

    public InterfaceReleaseService(InterfaceDefMapper interfaceDefMapper,
                                   InterfaceFieldDefMapper interfaceFieldDefMapper,
                                   InterfaceVersionMapper interfaceVersionMapper,
                                   ReleaseSnapshotService releaseSnapshotService,
                                   ValueSetReadService valueSetReadService) {
        this.interfaceDefMapper = interfaceDefMapper;
        this.interfaceFieldDefMapper = interfaceFieldDefMapper;
        this.interfaceVersionMapper = interfaceVersionMapper;
        this.releaseSnapshotService = releaseSnapshotService;
        this.valueSetReadService = valueSetReadService;
    }

    /**
     * 发布：发布前全量校验 → CAS（DRAFT→FROZEN）→ 写 interface_version → 写 rule_release 快照。
     * 重复发布 409；非 DRAFT 409；校验未通过 422（{@code details.errors}）。
     */
    @Transactional
    public InterfaceVersionResponse publish(Long interfaceId, String operator) {
        InterfaceDef def = requireInterface(interfaceId);
        if (FROZEN.equals(def.status())) {
            throw BizException.conflict("ING_INTERFACE_ALREADY_PUBLISHED",
                    "接口已发布，请勿重复发布（修改须先解冻回 DRAFT）：id=" + interfaceId);
        }
        if (!DRAFT.equals(def.status())) {
            throw BizException.conflict("ING_INTERFACE_NOT_DRAFT",
                    "仅 DRAFT 状态可发布：id=" + interfaceId + ", status=" + def.status());
        }
        String op = normalizeOperator(operator);

        List<InterfaceFieldDef> fields = interfaceFieldDefMapper.selectByInterfaceId(interfaceId);
        validatePublishable(def.code(), def.name(), fields);

        Map<String, Object> content = buildContent(def.code(), def.name(), def.description(), fields);
        String contentJson = CanonicalJson.serialize(content);
        String contentHash = CanonicalJson.sha256Hex(contentJson);
        Map<String, Object> dependency = buildDependency(fields);

        int versionNo = nextVersion(interfaceId);
        int rows = interfaceDefMapper.updateStatus(interfaceId, def.rowVersion(), DRAFT, FROZEN);
        if (rows == 0) {
            throw BizException.conflict("ING_INTERFACE_VERSION_CONFLICT",
                    "接口已被其他操作更新，请刷新后重试");
        }
        try {
            interfaceVersionMapper.insert(new InterfaceVersion(null, interfaceId, versionNo,
                    contentJson, contentHash, op, null));
        } catch (DuplicateKeyException e) {
            // 并发兜底：(interface_id, version_no) 唯一冲突，事务已中止，仅抛语义化 409
            throw BizException.conflict("ING_INTERFACE_VERSION_CONFLICT", "接口发布版本号冲突，请重试");
        }
        // 跨模块不可变快照（rule_release，config_type='interface_def'）：内容与 interface_version 一致，
        // 序列化规范同走 CanonicalJson；值集依赖固定版本，保证「字段及值集依赖版本」可追溯
        releaseSnapshotService.snapshot(SNAPSHOT_CONFIG_TYPE, interfaceId, content, dependency, op);

        return interfaceVersionMapper.selectByInterfaceId(interfaceId).stream()
                .filter(v -> v.versionNo().equals(versionNo))
                .findFirst()
                .map(InterfaceReleaseService::toResponse)
                .orElseThrow(() -> new IllegalStateException("版本插入后读取失败"));
    }

    /**
     * 解冻：状态 CAS（FROZEN→DRAFT 或 DISABLED→DRAFT，停用接口重新编辑的唯一路径），
     * 原地迁移不新建行；旧内容已由发布快照保留。
     */
    @Transactional
    public void unfreeze(Long interfaceId) {
        InterfaceDef def = requireInterface(interfaceId);
        String from;
        if (FROZEN.equals(def.status())) {
            from = FROZEN;
        } else if (DISABLED.equals(def.status())) {
            from = DISABLED;
        } else {
            throw BizException.conflict("ING_INTERFACE_NOT_FROZEN",
                    "接口未发布或未停用，无需解冻：id=" + interfaceId + ", status=" + def.status());
        }
        int rows = interfaceDefMapper.updateStatus(interfaceId, def.rowVersion(), from, DRAFT);
        if (rows == 0) {
            throw BizException.conflict("ING_INTERFACE_VERSION_CONFLICT",
                    "接口已被其他操作更新，请刷新后重试");
        }
    }

    /**
     * 停用：状态 CAS（FROZEN→DISABLED）；停用后不再被新批次/上游接收选择（接收端拒收归 P3-08）。
     */
    @Transactional
    public void disable(Long interfaceId) {
        InterfaceDef def = requireInterface(interfaceId);
        if (!FROZEN.equals(def.status())) {
            throw BizException.conflict("ING_INTERFACE_NOT_FROZEN",
                    "仅已发布（FROZEN）接口可停用：id=" + interfaceId + ", status=" + def.status());
        }
        int rows = interfaceDefMapper.updateStatus(interfaceId, def.rowVersion(), FROZEN, DISABLED);
        if (rows == 0) {
            throw BizException.conflict("ING_INTERFACE_VERSION_CONFLICT",
                    "接口已被其他操作更新，请刷新后重试");
        }
    }

    /**
     * 查询接口全部发布版本（version_no 倒序，最新在前）。
     */
    @Transactional(readOnly = true)
    public List<InterfaceVersionResponse> listVersions(Long interfaceId) {
        requireInterface(interfaceId);
        return interfaceVersionMapper.selectByInterfaceId(interfaceId).stream()
                .map(InterfaceReleaseService::toResponse)
                .toList();
    }

    // ===== 发布前全量校验（发布与模板导入共用） =====

    /**
     * 发布前全量校验（概要设计 §5.3 口径的接口侧落点）：头必备、字段行逐行完整性
     * （复用 {@link InterfaceDefService} 单行规则）、业务唯一键（至少 1 个参与字段且
     * 序号从 1 连续递增，组合 source_record_key 的前提，概要设计 §7.6 第 7 条）、
     * 值集引用有效（存在且未停用）。不通过以 422 携带 {@code details.errors} 完整明细拒绝。
     *
     * <p>值集有效性口径：值集存在（value_set.code 可查）且未停用（{@code effective_to IS NULL}）。
     * 依据：masterdata P2-08 以「截止日期」表达停用状态（PRD §4.4），停用值集不得再被
     * 新配置引用；effective_from 为启用起始日，允许提前配置（接收端按记录会计日期校验值项，
     * 发布时点不校验日期窗口）。
     */
    public void validatePublishable(String code, String name, List<InterfaceFieldDef> fields) {
        List<Map<String, String>> errors = new ArrayList<>();

        // 头必备（DB NOT NULL 兜底发布路径；模板导入路径由此校验拦截）
        if (InterfaceDefService.isBlank(code)) {
            errors.add(InterfaceDefService.fieldError(null, "CODE_REQUIRED", "接口编码 code 不能为空"));
        }
        if (InterfaceDefService.isBlank(name)) {
            errors.add(InterfaceDefService.fieldError(null, "NAME_REQUIRED", "接口名称 name 不能为空"));
        }

        // 字段行逐行完整性（与草稿行保存共用同一规则来源）
        for (InterfaceFieldDef field : fields) {
            errors.addAll(InterfaceDefService.fieldRuleErrors(
                    InterfaceDefService.FieldPayload.of(field)));
        }

        // 业务唯一键：至少 1 个字段参与，序号从 1 连续递增（概要设计 §7.6 第 7 条）
        List<Integer> orders = fields.stream()
                .filter(field -> Boolean.TRUE.equals(field.uniqueKeyFlag()))
                .map(InterfaceFieldDef::uniqueKeyOrder)
                .filter(java.util.Objects::nonNull)
                .sorted()
                .toList();
        if (orders.isEmpty()) {
            errors.add(InterfaceDefService.fieldError(null, "UNIQUE_KEY_REQUIRED",
                    "接口须至少配置 1 个参与业务唯一键的字段（组合 source_record_key 的前提）"));
        } else {
            if (orders.stream().distinct().count() != orders.size()) {
                errors.add(InterfaceDefService.fieldError(null, "UNIQUE_KEY_ORDER_DUPLICATED",
                        "业务唯一键序号存在重复"));
            }
            for (int i = 0; i < orders.size(); i++) {
                if (orders.get(i) != i + 1) {
                    errors.add(InterfaceDefService.fieldError(null, "UNIQUE_KEY_ORDER_NOT_CONTINUOUS",
                            "业务唯一键序号须从 1 起连续递增，当前：" + orders));
                    break;
                }
            }
        }

        // 值集引用：valueSetCode 非空 → 值集必须存在且未停用（同一编码只查一次）
        Set<String> valueSetCodes = new LinkedHashSet<>();
        for (InterfaceFieldDef field : fields) {
            if (!InterfaceDefService.isBlank(field.valueSetCode())) {
                valueSetCodes.add(field.valueSetCode());
            }
        }
        for (String valueSetCode : valueSetCodes) {
            var valueSet = valueSetReadService.findByCode(valueSetCode);
            if (valueSet.isEmpty()) {
                errors.add(InterfaceDefService.fieldError(null, "VALUE_SET_NOT_FOUND",
                        "值集不存在：" + valueSetCode));
            } else if (valueSet.get().effectiveTo() != null) {
                errors.add(InterfaceDefService.fieldError(null, "VALUE_SET_DISABLED",
                        "值集已停用，不可被新配置引用：" + valueSetCode));
            }
        }

        if (!errors.isEmpty()) {
            throw BizException.unprocessable("ING_INTERFACE_VALIDATE_FAILED",
                    "发布前完整性校验未通过", Map.of("errors", errors));
        }
    }

    /**
     * 接口内容快照（发布 content_json / 模板导出 interface 对象共用）：头 code/name/description
     * + fields[]（行结构经 {@link InterfaceDefService#fieldContent}，键序固定自解释），
     * 字段行按显示顺序、字段编码升序（Mapper 查询序，确定可复现）。
     */
    public Map<String, Object> buildContent(String code, String name, String description,
                                            List<InterfaceFieldDef> fields) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("code", code);
        content.put("name", name);
        content.put("description", description);
        List<Map<String, Object>> fieldList = new ArrayList<>();
        for (InterfaceFieldDef field : fields) {
            fieldList.add(InterfaceDefService.fieldContent(
                    InterfaceDefService.FieldPayload.of(field)));
        }
        content.put("fields", fieldList);
        return content;
    }

    // ===== 私有辅助 =====

    /**
     * 值集依赖快照：内联字段行引用的值集头 + 值项（按值集编码升序；值项按显示顺序），
     * 固定 id/版本/有效期，保证「字段及值集依赖版本」可追溯（与 rule 映射依赖快照同构，
     * 以 valueSetCode 为键——接口字段行按编码引用值集）。
     */
    private Map<String, Object> buildDependency(List<InterfaceFieldDef> fields) {
        TreeSet<String> valueSetCodes = new TreeSet<>();
        for (InterfaceFieldDef field : fields) {
            if (!InterfaceDefService.isBlank(field.valueSetCode())) {
                valueSetCodes.add(field.valueSetCode());
            }
        }

        List<Map<String, Object>> valueSets = new ArrayList<>();
        for (String valueSetCode : valueSetCodes) {
            valueSetReadService.findByCode(valueSetCode).ifPresent(vs -> {
                Map<String, Object> valueSetMap = new LinkedHashMap<>();
                valueSetMap.put("code", vs.code());
                valueSetMap.put("id", vs.id());
                valueSetMap.put("name", vs.name());
                valueSetMap.put("definitionType", vs.definitionType());
                valueSetMap.put("version", vs.version());
                valueSetMap.put("effectiveFrom", localDateText(vs.effectiveFrom()));
                valueSetMap.put("effectiveTo", localDateText(vs.effectiveTo()));

                List<Map<String, Object>> valueItems = new ArrayList<>();
                for (ValueSetItem item : valueSetReadService.listItems(vs.id())) {
                    Map<String, Object> itemMap = new LinkedHashMap<>();
                    itemMap.put("itemCode", item.itemCode());
                    itemMap.put("itemLabel", item.itemLabel());
                    itemMap.put("displayOrder", item.displayOrder());
                    itemMap.put("enabled", item.enabled());
                    itemMap.put("version", item.version());
                    itemMap.put("effectiveFrom", localDateText(item.effectiveFrom()));
                    itemMap.put("effectiveTo", localDateText(item.effectiveTo()));
                    valueItems.add(itemMap);
                }
                valueSetMap.put("items", valueItems);
                valueSets.add(valueSetMap);
            });
        }
        Map<String, Object> dependency = new LinkedHashMap<>();
        dependency.put("valueSets", valueSets);
        return dependency;
    }

    private InterfaceDef requireInterface(Long id) {
        return interfaceDefMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("ING_INTERFACE_NOT_FOUND",
                        "接口不存在：id=" + id));
    }

    /** 同接口内版本号取 max+1（发布事务内分配，唯一索引兜底并发） */
    private int nextVersion(Long interfaceId) {
        Integer max = interfaceVersionMapper.selectMaxVersionNo(interfaceId);
        return max == null ? 1 : max + 1;
    }

    private static String normalizeOperator(String operator) {
        if (operator == null || operator.isBlank()) {
            return DEFAULT_OPERATOR;
        }
        return operator.trim();
    }

    private static String localDateText(LocalDate date) {
        return date == null ? null : date.toString();
    }

    private static InterfaceVersionResponse toResponse(InterfaceVersion version) {
        return new InterfaceVersionResponse(version.id(), version.interfaceId(), version.versionNo(),
                version.contentJson(), version.contentHash(), version.operator(), version.createdAt());
    }
}
