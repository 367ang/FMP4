package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.audit.api.Audited;
import com.fmp.accounting.audit.domain.AuditAction;
import com.fmp.accounting.ingestion.api.ConfigPackageImportRequest;
import com.fmp.accounting.ingestion.api.ConfigPackageImportResult;
import com.fmp.accounting.ingestion.api.DataRuleCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceDefResponse;
import com.fmp.accounting.ingestion.api.InterfaceTemplateImportRequest;
import com.fmp.accounting.ingestion.domain.DataRule;
import com.fmp.accounting.ingestion.domain.InterfaceDef;
import com.fmp.accounting.ingestion.infra.DataRuleMapper;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * PAY_ORDER 演示配置包导入用例（P3-11 / issue #15 验收 4：可重复导入且不覆盖已发布版本）。
 *
 * <p><b>单事务</b>：接口与数据规则在同一数据库事务内导入并发布，任一失败整体回滚，
 * 不留半份配置。接口经 {@link InterfaceTemplateService#importTemplate} 既有能力导入
 * （哈希复算 + 发布前全量校验 + DRAFT 草稿），数据规则经 {@link DataRuleService}
 * 创建（字段行校验与草稿保存同一口径）。
 *
 * <p><b>幂等口径</b>（重复导入不覆盖）：对象 code 已存在（任意状态）一律 SKIPPED 跳过——
 * 已发布版本（interface_version / rule_release 快照）不可被导入覆盖；不存在才导入为 DRAFT
 * 并<b>自动发布</b>（接口 DRAFT→FROZEN + interface_version；规则 DRAFT→FROZEN + rule_release
 * 快照，均沿用既有发布服务的 CAS 状态机）——自动发布使「导入即可演示 HTTPS 全链路」，
 * 无需手工补发布。重复导入返回全 SKIPPED 摘要，幂等可重放。
 *
 * <p><b>哈希校验（篡改拒绝 422）</b>：接口模板对归一后内容复算（与发布/导出同一构建器
 * {@link InterfaceReleaseService#buildContent}）；数据规则对 rule 节点 CanonicalJson 规范
 * 序列化复算（配置包文件生成与导入同源）。哈希校验先于存在性判断——即使对象已存在
 * （SKIPPED 分支），被篡改的配置包也整体拒绝。
 *
 * <p>边界：一期演示配置包不带筛选门控（filterGroupCode 固定 null）与映射取值
 * （mappingDefId 固定 null）——条件组/映射依赖版本内联不在配置包自解释范围内。
 */
@Service
public class ConfigPackageImportService {

    /** 数据规则配置格式版本（当前支持 1） */
    private static final int DATA_RULE_CONFIG_VERSION = 1;

    /** 无登录上下文动作（发布）的操作人缺省（真实操作人由审计日志承载） */
    private static final String DEFAULT_OPERATOR = "system";

    private final InterfaceTemplateService interfaceTemplateService;
    private final InterfaceReleaseService interfaceReleaseService;
    private final DataRuleService dataRuleService;
    private final DataRuleReleaseService dataRuleReleaseService;
    private final InterfaceDefMapper interfaceDefMapper;
    private final DataRuleMapper dataRuleMapper;
    private final ObjectMapper objectMapper;

    public ConfigPackageImportService(InterfaceTemplateService interfaceTemplateService,
                                      InterfaceReleaseService interfaceReleaseService,
                                      DataRuleService dataRuleService,
                                      DataRuleReleaseService dataRuleReleaseService,
                                      InterfaceDefMapper interfaceDefMapper,
                                      DataRuleMapper dataRuleMapper,
                                      ObjectMapper objectMapper) {
        this.interfaceTemplateService = interfaceTemplateService;
        this.interfaceReleaseService = interfaceReleaseService;
        this.dataRuleService = dataRuleService;
        this.dataRuleReleaseService = dataRuleReleaseService;
        this.interfaceDefMapper = interfaceDefMapper;
        this.dataRuleMapper = dataRuleMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 导入配置包：哈希校验（先于存在性）→ 接口导入/跳过 → 数据规则导入/跳过（单事务）。
     * 返回逐对象摘要（IMPORTED/SKIPPED）。
     */
    @Audited(action = AuditAction.INSERT, objectType = "config_package",
            objectId = "#request.dataRule().rule().code()",
            afterValue = "{interfaceCode: #request.interfaceTemplate().content().code(), "
                    + "dataRuleCode: #request.dataRule().rule().code(), result: #result}")
    @Transactional
    public ConfigPackageImportResult importPackage(ConfigPackageImportRequest request) {
        List<ConfigPackageImportResult.ObjectResult> objects = new ArrayList<>();
        objects.add(importInterface(request.interfaceTemplate()));
        objects.add(importDataRule(request.dataRule()));
        return new ConfigPackageImportResult(objects);
    }

    // ===== 接口侧 =====

    /**
     * 接口模板导入：哈希复算（篡改 422）→ code 已存在 SKIPPED（不覆盖已发布版本）→
     * 不存在经 {@code importTemplate} 导入为 DRAFT → 自动发布（DRAFT→FROZEN）。
     */
    private ConfigPackageImportResult.ObjectResult importInterface(InterfaceTemplateImportRequest template) {
        String code = template.content().code();
        // 哈希复算先于存在性判断：篡改的配置包即使全部 SKIPPED 也整体拒绝
        var fields = template.content().fields() == null ? List.<com.fmp.accounting.ingestion.domain.InterfaceFieldDef>of()
                : template.content().fields().stream().map(InterfaceTemplateService::toDomainSnapshot).toList();
        Map<String, Object> content = interfaceReleaseService.buildContent(
                template.content().code(), template.content().name(),
                template.content().description(), fields);
        String recomputed = CanonicalJson.sha256Hex(CanonicalJson.serialize(content));
        if (!recomputed.equals(template.contentHash())) {
            throw hashMismatch("接口模板", "ING_TEMPLATE_HASH_MISMATCH", recomputed);
        }
        if (interfaceDefMapper.selectByCode(code).isPresent()) {
            return new ConfigPackageImportResult.ObjectResult("interface_def", code,
                    ConfigPackageImportResult.STATUS_SKIPPED, "接口编码已存在，跳过不覆盖（含已发布版本）：" + code);
        }
        InterfaceDefResponse created = interfaceTemplateService.importTemplate(template);
        var version = interfaceReleaseService.publish(created.id(), DEFAULT_OPERATOR);
        return new ConfigPackageImportResult.ObjectResult("interface_def", code,
                ConfigPackageImportResult.STATUS_IMPORTED,
                "已导入并发布 v" + version.versionNo() + "（contentHash 校验通过）：" + code);
    }

    // ===== 数据规则侧 =====

    /**
     * 数据规则导入：哈希复算（对 rule 节点 CanonicalJson）→ code 已存在 SKIPPED →
     * 不存在经 {@code DataRuleService} 创建（字段行校验复用既有规则）→ 自动发布
     * （DRAFT→FROZEN + rule_release 快照）。
     */
    private ConfigPackageImportResult.ObjectResult importDataRule(
            ConfigPackageImportRequest.DataRulePackageImportRequest pkg) {
        if (pkg.configVersion() == null || pkg.configVersion() != DATA_RULE_CONFIG_VERSION) {
            throw BizException.unprocessable("ING_PACKAGE_VERSION_UNSUPPORTED",
                    "数据规则配置格式版本不支持，当前支持：v" + DATA_RULE_CONFIG_VERSION,
                    Map.of("errors", List.of(Map.of("rule", "CONFIG_VERSION_UNSUPPORTED",
                            "message", "configVersion=" + pkg.configVersion()))));
        }
        ConfigPackageImportRequest.DataRulePackageRule rule = pkg.rule();
        // 哈希复算先于存在性判断：rule 节点转 Map 后 CanonicalJson 规范序列化（键排序单源）
        Map<String, Object> ruleMap = objectMapper.convertValue(
                rule, new TypeReference<LinkedHashMap<String, Object>>() {
                });
        String recomputed = CanonicalJson.sha256Hex(CanonicalJson.serialize(ruleMap));
        if (!recomputed.equals(pkg.contentHash())) {
            throw hashMismatch("数据规则", "ING_PACKAGE_HASH_MISMATCH", recomputed);
        }
        if (dataRuleMapper.selectByCode(rule.code()).isPresent()) {
            return new ConfigPackageImportResult.ObjectResult("data_rule", rule.code(),
                    ConfigPackageImportResult.STATUS_SKIPPED, "数据规则编码已存在，跳过不覆盖（含已发布版本）：" + rule.code());
        }
        Long ruleId = createRule(rule);
        var version = dataRuleReleaseService.publish(ruleId, DEFAULT_OPERATOR);
        return new ConfigPackageImportResult.ObjectResult("data_rule", rule.code(),
                ConfigPackageImportResult.STATUS_IMPORTED,
                "已导入并发布 v" + version.versionNo() + "（releaseId=" + version.id() + "）：" + rule.code());
    }

    /** 创建规则头 + 字段行（校验复用 DataRuleService 既有口径；requestId 每次导入新生成，重放由 code 存在性挡住）。 */
    private Long createRule(ConfigPackageImportRequest.DataRulePackageRule rule) {
        if (rule.filterGroupCode() != null) {
            throw BizException.unprocessable("ING_PACKAGE_FILTER_GROUP_UNSUPPORTED",
                    "一期演示配置包不支持筛选门控（filterGroupCode 须为空）：" + rule.filterGroupCode(),
                    Map.of("errors", List.of(Map.of("rule", "FILTER_GROUP_UNSUPPORTED",
                            "message", "filterGroupCode=" + rule.filterGroupCode()))));
        }
        Long interfaceId = interfaceDefMapper.selectByCode(rule.interfaceCode())
                .orElseThrow(() -> BizException.unprocessable("ING_PACKAGE_INTERFACE_NOT_FOUND",
                        "数据规则绑定接口不存在（先导入 interfaceTemplate）："
                                + rule.interfaceCode(),
                        Map.of("errors", List.of(Map.of("rule", "INTERFACE_NOT_FOUND",
                                "message", "interfaceCode=" + rule.interfaceCode())))))
                .id();
        String requestId = "pkg-" + UUID.randomUUID();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                rule.code(), rule.name(), rule.description(), interfaceId, rule.targetType(),
                null, Boolean.TRUE.equals(rule.updateExisting()), requestId)).id();
        for (ConfigPackageImportRequest.DataRulePackageField field : rule.fields()) {
            dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                    field.targetField(), field.sourceType(), field.sourceFieldCode(),
                    field.constantValue(), field.mappingDefId(), field.symbol(),
                    Boolean.TRUE.equals(field.updateFlag()), field.displayOrder(),
                    "pkg-" + UUID.randomUUID()));
        }
        return ruleId;
    }

    /** 哈希失配统一 422（details 携带期望哈希，供配置包校准排障；密钥类信息不经此通道）。 */
    private BizException hashMismatch(String objectType, String code, String recomputed) {
        return BizException.unprocessable(code,
                objectType + "内容哈希校验失败，内容可能被篡改，拒绝导入",
                Map.of("errors", List.of(Map.of(
                        "rule", "PACKAGE_HASH_MISMATCH",
                        "message", "contentHash 与内容复算值不一致（期望：" + recomputed + "）"))));
    }
}
