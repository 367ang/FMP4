package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.api.InterfaceDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceDefResponse;
import com.fmp.accounting.ingestion.api.InterfaceDefUpdateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceTemplateField;
import com.fmp.accounting.ingestion.api.InterfaceTemplateImportRequest;
import com.fmp.accounting.ingestion.api.InterfaceTemplateInterface;
import com.fmp.accounting.ingestion.api.InterfaceTemplateResponse;
import com.fmp.accounting.ingestion.api.InterfaceVersionResponse;
import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceFieldDefMapper;
import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import com.fmp.accounting.shared.support.TestDb;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 接口发布 + 配置模板导入/导出集成测试（P3-07，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev_p307}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code INTERFACE_RELEASE_IT_LOCAL=true} 启用。
 *
 * <p>Flyway 保持 enabled：启动时对本地库补跑 V16__interface_version.sql，
 * 迁移可执行性与 (interface_id, version_no) 唯一索引由真实库兜底。
 *
 * <p>数据隔离：每个用例用随机编码前缀创建接口/值集，多次执行互不影响；
 * 发布版本与 rule_release 快照不可变且只追加，无需清理。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.InterfaceReleaseServiceIT#isLocalPgEnabled",
        disabledReason = "未设置 INTERFACE_RELEASE_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class InterfaceReleaseServiceIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("INTERFACE_RELEASE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        // 保持 Flyway enabled：真实库补跑 V16，迁移可执行性由本测试兜底
    }

    @Autowired
    private InterfaceDefService interfaceDefService;

    @Autowired
    private InterfaceReleaseService interfaceReleaseService;

    @Autowired
    private InterfaceTemplateService interfaceTemplateService;

    @Autowired
    private InterfaceDefMapper interfaceDefMapper;

    @Autowired
    private InterfaceFieldDefMapper interfaceFieldDefMapper;

    @Autowired
    private ValueSetMapper valueSetMapper;

    @Autowired
    private ValueSetItemMapper valueSetItemMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 发布生成不可变版本_解冻回草稿后旧版本保留() {
        Long interfaceId = createInterfaceWithFields(null);

        // 发布：DRAFT→FROZEN，生成 v1
        InterfaceVersionResponse first = interfaceReleaseService.publish(interfaceId, "tester");
        assertThat(first.versionNo()).isEqualTo(1);
        assertThat(first.contentHash()).matches("[0-9a-f]{64}");
        assertThat(statusOf(interfaceId)).isEqualTo("FROZEN");
        assertThat(first.contentJson()).contains("\"bizNo\"").contains("\"amount\"");
        // 同接口并发发布由唯一索引兜底：v1 已存在
        Integer versionCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_version WHERE interface_id = ?", Integer.class, interfaceId);
        assertThat(versionCount).isEqualTo(1);
        // 跨模块快照同事务写入：config_type='interface_def'，内容哈希与 interface_version 一致
        // （JSONB 列读回为 PG 规范化文本，内容断言用包含语义，不做字节精确比对）
        Map<String, Object> release = jdbcTemplate.queryForMap(
                "SELECT version_no, content_hash, content_json::text AS content_json_text FROM rule_release "
                        + "WHERE config_type = 'interface_def' AND config_id = ? AND version_no = 1", interfaceId);
        assertThat(release.get("content_hash")).isEqualTo(first.contentHash());
        assertThat(((String) release.get("content_json_text"))).contains("\"bizNo\"");

        // 已发布后：重复发布 409、普通更新路径拒改（只读）、删除 409
        assertThatThrownBy(() -> interfaceReleaseService.publish(interfaceId, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_ALREADY_PUBLISHED");
        assertThatThrownBy(() -> interfaceDefService.update(interfaceId, new InterfaceDefUpdateRequest(
                codeOf(interfaceId), "已发布改名", null, 1L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FROZEN");
        assertThatThrownBy(() -> interfaceDefService.delete(interfaceId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FROZEN");

        // 解冻：原地 CAS 回 DRAFT（同一行，row_version 递增），历史版本保留
        Long rowVersionBeforeUnfreeze = interfaceDefMapper.selectById(interfaceId).orElseThrow().rowVersion();
        interfaceReleaseService.unfreeze(interfaceId);
        var after = interfaceDefMapper.selectById(interfaceId).orElseThrow();
        assertThat(after.status()).isEqualTo("DRAFT");
        assertThat(after.id()).isEqualTo(interfaceId);
        assertThat(after.rowVersion()).isEqualTo(rowVersionBeforeUnfreeze + 1);
        assertThat(interfaceReleaseService.listVersions(interfaceId)).hasSize(1);

        // 修改内容后重新发布：v2 生成，v1 内容与哈希不变（旧版本永久保留）
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "memo", "备注", "LINE", "CHAR", false, 128, null, null, false, null, 40, requestId()));
        InterfaceVersionResponse second = interfaceReleaseService.publish(interfaceId, null);
        assertThat(second.versionNo()).isEqualTo(2);
        assertThat(second.contentHash()).isNotEqualTo(first.contentHash());

        List<InterfaceVersionResponse> versions = interfaceReleaseService.listVersions(interfaceId);
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).versionNo()).isEqualTo(2);
        assertThat(versions.get(1).versionNo()).isEqualTo(1);
        assertThat(versions.get(1).contentHash()).isEqualTo(first.contentHash());
        String v1Content = jdbcTemplate.queryForObject(
                "SELECT content_json::text FROM interface_version WHERE interface_id = ? AND version_no = 1",
                String.class, interfaceId);
        assertThat(v1Content).isEqualTo(first.contentJson());
        Integer releaseCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rule_release WHERE config_type = 'interface_def' AND config_id = ?",
                Integer.class, interfaceId);
        assertThat(releaseCount).isEqualTo(2);
    }

    @Test
    void 停用后经解冻恢复编辑_DISABLED到DRAFT() {
        Long interfaceId = createInterfaceWithFields(null);

        interfaceReleaseService.publish(interfaceId, null);
        interfaceReleaseService.disable(interfaceId);
        assertThat(statusOf(interfaceId)).isEqualTo("DISABLED");

        // 已停用重复停用：前置状态不符 409
        assertThatThrownBy(() -> interfaceReleaseService.disable(interfaceId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_NOT_FROZEN");
        // 已停用重复发布 409
        assertThatThrownBy(() -> interfaceReleaseService.publish(interfaceId, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_NOT_DRAFT");

        // 解冻：DISABLED→DRAFT（停用接口重新编辑的唯一路径），再发布生成 v2
        interfaceReleaseService.unfreeze(interfaceId);
        assertThat(statusOf(interfaceId)).isEqualTo("DRAFT");
        InterfaceVersionResponse second = interfaceReleaseService.publish(interfaceId, null);
        assertThat(second.versionNo()).isEqualTo(2);
    }

    @Test
    void 删除已有发布版本的接口被拒_即使已回草稿() {
        Long interfaceId = createInterfaceWithFields(null);
        interfaceReleaseService.publish(interfaceId, null);
        interfaceReleaseService.unfreeze(interfaceId);
        assertThat(statusOf(interfaceId)).isEqualTo("DRAFT");

        assertThatThrownBy(() -> interfaceDefService.delete(interfaceId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_HAS_VERSIONS");
    }

    @Test
    void 发布前校验失败拒绝发布_唯一键与值集明细完整() {
        // 未配置业务唯一键 → UNIQUE_KEY_REQUIRED，状态保持 DRAFT，不生成版本
        Long noUniqueKeyId = interfaceDefService.create(new InterfaceDefCreateRequest(
                randomCode(), "无唯一键接口", null, requestId())).id();
        interfaceDefService.addField(noUniqueKeyId, new InterfaceFieldDefCreateRequest(
                "memo", "备注", "LINE", "CHAR", false, 64, null, null, false, null, 10, requestId()));

        BizException noUniqueKey = catchPublish(noUniqueKeyId);
        assertThat(noUniqueKey.getCode()).isEqualTo("ING_INTERFACE_VALIDATE_FAILED");
        assertThat(errorsOf(noUniqueKey)).anySatisfy(err ->
                assertThat(err.get("rule")).isEqualTo("UNIQUE_KEY_REQUIRED"));
        assertThat(statusOf(noUniqueKeyId)).isEqualTo("DRAFT");
        Integer versions = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_version WHERE interface_id = ?", Integer.class, noUniqueKeyId);
        assertThat(versions).isZero();

        // 唯一键序号不连续（1、3）→ UNIQUE_KEY_ORDER_NOT_CONTINUOUS
        Long gapId = interfaceDefService.create(new InterfaceDefCreateRequest(
                randomCode(), "序号缺口接口", null, requestId())).id();
        interfaceDefService.addField(gapId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
        interfaceDefService.addField(gapId, new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 3, 20, requestId()));
        BizException gap = catchPublish(gapId);
        assertThat(errorsOf(gap)).anySatisfy(err ->
                assertThat(err.get("rule")).isEqualTo("UNIQUE_KEY_ORDER_NOT_CONTINUOUS"));

        // 值集不存在 → VALUE_SET_NOT_FOUND
        Long missingValueSetId = interfaceDefService.create(new InterfaceDefCreateRequest(
                randomCode(), "值集缺失接口", null, requestId())).id();
        interfaceDefService.addField(missingValueSetId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, "NO_SUCH_VALUE_SET", true, 1, 10, requestId()));
        BizException missing = catchPublish(missingValueSetId);
        assertThat(errorsOf(missing)).anySatisfy(err ->
                assertThat(err.get("rule")).isEqualTo("VALUE_SET_NOT_FOUND"));

        // 值集已停用（effective_to 非空）→ VALUE_SET_DISABLED（P2-08 停用后不得被新配置引用）
        String disabledCode = createValueSet("VSD_" + randomCode(), LocalDate.of(2026, 1, 1));
        Long disabledValueSetId = interfaceDefService.create(new InterfaceDefCreateRequest(
                randomCode(), "值集停用接口", null, requestId())).id();
        interfaceDefService.addField(disabledValueSetId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, disabledCode, true, 1, 10, requestId()));
        BizException disabled = catchPublish(disabledValueSetId);
        assertThat(errorsOf(disabled)).anySatisfy(err ->
                assertThat(err.get("rule")).isEqualTo("VALUE_SET_DISABLED"));
    }

    @Test
    void 发布快照内联值集依赖_字段及值集依赖版本可追溯() {
        String valueSetCode = createValueSet("VSP_" + randomCode(), null);
        Long interfaceId = createInterfaceWithFields(valueSetCode);

        InterfaceVersionResponse version = interfaceReleaseService.publish(interfaceId, "tester");
        // JSONB 读回为 PG 规范化文本（键值间含空格），按包含语义断言值集引用已固化进内容快照
        assertThat(version.contentJson()).contains(valueSetCode);

        String dependencyJson = jdbcTemplate.queryForObject(
                "SELECT dependency_json::text FROM rule_release WHERE config_type = 'interface_def' "
                        + "AND config_id = ? AND version_no = 1", String.class, interfaceId);
        assertThat(dependencyJson).contains(valueSetCode);
        assertThat(dependencyJson).contains("valueSets").contains("items").contains("version");
        assertThat(dependencyJson).contains("DR");
    }

    @Test
    void 模板往返_导出导入重建草稿且发布哈希一致() {
        String valueSetCode = createValueSet("VST_" + randomCode(), null);
        Long sourceId = createInterfaceWithFields(valueSetCode);
        InterfaceVersionResponse sourceVersion = interfaceReleaseService.publish(sourceId, null);

        // 导出：templateVersion=1、interface 内容、contentHash 与发布哈希一致
        InterfaceTemplateResponse template = interfaceTemplateService.export(sourceId);
        assertThat(template.templateVersion()).isEqualTo(1);
        assertThat(template.content().code()).isEqualTo(codeOf(sourceId));
        assertThat(template.content().fields()).hasSize(3);
        assertThat(template.contentHash()).isEqualTo(sourceVersion.contentHash());

        // 原样导入：code 已存在 → 409，不覆盖既有接口
        assertThatThrownBy(() -> interfaceTemplateService.importTemplate(
                new InterfaceTemplateImportRequest(template.templateVersion(), template.content(), template.contentHash())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_CODE_DUPLICATED");

        // 换新编码重签哈希后导入：生成新 DRAFT 草稿，字段行与源接口一致
        String newCode = randomCode();
        InterfaceTemplateImportRequest resign = resignWithCode(template, newCode);
        InterfaceDefResponse imported = interfaceTemplateService.importTemplate(resign);
        assertThat(imported.status()).isEqualTo("DRAFT");
        assertThat(imported.code()).isEqualTo(newCode);

        List<InterfaceFieldDef> importedFields = interfaceFieldDefMapper.selectByInterfaceId(imported.id());
        List<InterfaceFieldDef> sourceFields = interfaceFieldDefMapper.selectByInterfaceId(sourceId);
        assertThat(importedFields).hasSize(sourceFields.size());
        for (int i = 0; i < sourceFields.size(); i++) {
            InterfaceFieldDef s = sourceFields.get(i);
            InterfaceFieldDef t = importedFields.get(i);
            assertThat(t.fieldCode()).isEqualTo(s.fieldCode());
            assertThat(t.fieldType()).isEqualTo(s.fieldType());
            assertThat(t.required()).isEqualTo(s.required());
            assertThat(t.uniqueKeyFlag()).isEqualTo(s.uniqueKeyFlag());
            assertThat(t.uniqueKeyOrder()).isEqualTo(s.uniqueKeyOrder());
            assertThat(t.valueSetCode()).isEqualTo(s.valueSetCode());
        }

        // 导入草稿发布后再次导出：同内容导出/发布哈希一致（模板往返后哈希可复算）
        InterfaceVersionResponse importedVersion = interfaceReleaseService.publish(imported.id(), null);
        InterfaceTemplateResponse importedTemplate = interfaceTemplateService.export(imported.id());
        assertThat(importedTemplate.contentHash()).isEqualTo(importedVersion.contentHash());

        // 审计：导入动作落 audit_log（对象=新接口编码，摘要含来源哈希）
        Integer auditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE object_type = 'interface_def' AND object_id = ? "
                        + "AND action = 'INSERT'", Integer.class, newCode);
        assertThat(auditCount).isEqualTo(1);
        String afterValue = jdbcTemplate.queryForObject(
                "SELECT after_value::text FROM audit_log WHERE object_type = 'interface_def' "
                        + "AND object_id = ? AND action = 'INSERT' ORDER BY id DESC LIMIT 1", String.class, newCode);
        assertThat(afterValue).contains(resign.contentHash());
    }

    @Test
    void 篡改哈希与不支持版本拒绝导入() {
        Long sourceId = createInterfaceWithFields(null);
        InterfaceTemplateResponse template = interfaceTemplateService.export(sourceId);

        // 篡改字段内容但保留原哈希 → 422 TEMPLATE_HASH_MISMATCH
        InterfaceTemplateField tamperedField = new InterfaceTemplateField(
                "bizNo", "业务单号", "LINE", "CHAR", true, 65, null, null, true, 1, 10);
        InterfaceTemplateInterface tamperedContent = new InterfaceTemplateInterface(
                template.content().code(), template.content().name(), template.content().description(),
                List.of(tamperedField));
        assertThatThrownBy(() -> interfaceTemplateService.importTemplate(
                new InterfaceTemplateImportRequest(1, tamperedContent, template.contentHash())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_TEMPLATE_HASH_MISMATCH");

        // 内容未动、直接改哈希 → 同样 422（哈希与内容重算值不一致）
        assertThatThrownBy(() -> interfaceTemplateService.importTemplate(
                new InterfaceTemplateImportRequest(1, template.content(), "tampered-hash")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_TEMPLATE_HASH_MISMATCH");

        // 模板格式版本不支持 → 422 TEMPLATE_VERSION_UNSUPPORTED
        assertThatThrownBy(() -> interfaceTemplateService.importTemplate(
                new InterfaceTemplateImportRequest(99, template.content(), template.contentHash())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_TEMPLATE_VERSION_UNSUPPORTED");
    }

    // ===== 测试辅助 =====

    /**
     * 以新编码重签模板哈希（外部模板工具换码重建的等价行为）：
     * 经 InterfaceReleaseService.buildContent 同一构建器重建内容后计算规范哈希。
     */
    private InterfaceTemplateImportRequest resignWithCode(InterfaceTemplateResponse template, String newCode) {
        List<InterfaceFieldDef> fields = template.content().fields().stream()
                .map(f -> new InterfaceFieldDef(null, null, f.fieldCode(), f.fieldName(), f.scope(),
                        f.fieldType(), f.required(), f.length(), f.precision(), f.valueSetCode(),
                        f.uniqueKeyFlag(), f.uniqueKeyOrder(), f.displayOrder(), null, null, null))
                .toList();
        Map<String, Object> content = interfaceReleaseService.buildContent(newCode,
                template.content().name(), template.content().description(), fields);
        String hash = CanonicalJson.sha256Hex(CanonicalJson.serialize(content));
        return new InterfaceTemplateImportRequest(template.templateVersion(),
                new InterfaceTemplateInterface(newCode, template.content().name(),
                        template.content().description(), template.content().fields()),
                hash);
    }

    /** 建接口 + 三个字段（bizNo 唯一键 1、transDate 唯一键 2、amount 金额）；valueSetCode 非空时 bizNo 引用值集 */
    private Long createInterfaceWithFields(String valueSetCode) {
        var created = interfaceDefService.create(new InterfaceDefCreateRequest(
                randomCode(), "发布测试接口", null, requestId()));
        interfaceDefService.addField(created.id(), new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, valueSetCode, true, 1, 10, requestId()));
        interfaceDefService.addField(created.id(), new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 2, 20, requestId()));
        interfaceDefService.addField(created.id(), new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", true, null, 2, null, false, null, 30, requestId()));
        return created.id();
    }

    /** 建值集 + 一个值项（DR）；effectiveTo 非空表示停用态 */
    private String createValueSet(String code, LocalDate effectiveTo) {
        valueSetMapper.insert(new ValueSet(null, code, "测试值集", null, "FREE",
                LocalDate.of(2026, 1, 1), effectiveTo, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(code).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "DR", "借方", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
        return code;
    }

    private BizException catchPublish(Long interfaceId) {
        return org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> interfaceReleaseService.publish(interfaceId, null), BizException.class);
    }

    private String statusOf(Long interfaceId) {
        return interfaceDefMapper.selectById(interfaceId).orElseThrow().status();
    }

    private String codeOf(Long interfaceId) {
        return interfaceDefMapper.selectById(interfaceId).orElseThrow().code();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, String>> errorsOf(BizException e) {
        assertThat(e.getDetails()).isNotNull();
        Object errors = e.getDetails().get("errors");
        assertThat(errors).isInstanceOf(List.class);
        return (List<Map<String, String>>) errors;
    }

    private static String randomCode() {
        return "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }
}
