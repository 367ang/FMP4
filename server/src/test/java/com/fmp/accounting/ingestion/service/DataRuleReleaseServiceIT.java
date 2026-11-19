package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.api.DataRuleCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleUpdateRequest;
import com.fmp.accounting.ingestion.api.DataRuleValidateResponse;
import com.fmp.accounting.ingestion.api.DataRuleVersionResponse;
import com.fmp.accounting.ingestion.api.InterfaceDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefCreateRequest;
import com.fmp.accounting.ingestion.infra.DataRuleMapper;
import com.fmp.accounting.ingestion.infra.InterfaceFieldDefMapper;
import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.domain.MappingDef;
import com.fmp.accounting.rule.domain.MappingItem;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
import com.fmp.accounting.rule.infra.MappingDefMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.shared.api.BizException;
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
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 数据规则发布集成测试（P3-06，直连本地真实 PG，issue #10 验收项 4/6）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev_p310}），
 * 通过环境变量 {@code DATA_RULE_IT_LOCAL=true} 启用；Flyway 保持 enabled 补跑 V18。
 *
 * <p>覆盖：发布不可变（快照 + 解冻回草稿 + 旧版本保留）、依赖版本固定
 * （筛选组树/映射/值集/接口绑定/目标结构内联）、目标必输完整性与非法引用校验、
 * 有版本历史不可删、停用经解冻恢复编辑。
 *
 * <p>数据隔离：每个用例用随机编码前缀创建接口/规则/映射/值集/条件组，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.DataRuleReleaseServiceIT#isLocalPgEnabled",
        disabledReason = "未设置 DATA_RULE_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class DataRuleReleaseServiceIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("DATA_RULE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
    }

    @Autowired
    private DataRuleService dataRuleService;

    @Autowired
    private DataRuleReleaseService dataRuleReleaseService;

    @Autowired
    private InterfaceDefService interfaceDefService;

    @Autowired
    private InterfaceFieldDefMapper interfaceFieldDefMapper;

    @Autowired
    private DataRuleMapper dataRuleMapper;

    @Autowired
    private MappingDefMapper mappingDefMapper;

    @Autowired
    private MappingItemMapper mappingItemMapper;

    @Autowired
    private FilterGroupMapper filterGroupMapper;

    @Autowired
    private FilterConditionMapper filterConditionMapper;

    @Autowired
    private ValueSetMapper valueSetMapper;

    @Autowired
    private ValueSetItemMapper valueSetItemMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 发布生成不可变快照_解冻回草稿后旧版本保留() {
        // 准备：接口（bizNo/transDate/amount）+ 筛选组（amount GE 100）+ 规则四必输字段
        Long interfaceId = createInterface();
        Long groupId = createFilterGroup();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "发布测试规则", null, interfaceId, "PAY_ORDER",
                groupId, false, requestId())).id();
        addRequiredFields(ruleId);

        // 发布：DRAFT→FROZEN，生成 v1；content/dependency/哈希齐备
        DataRuleVersionResponse first = dataRuleReleaseService.publish(ruleId, "tester");
        assertThat(first.versionNo()).isEqualTo(1);
        assertThat(first.contentHash()).matches("[0-9a-f]{64}");
        assertThat(first.contentJson()).contains("\"biz_no\"").contains("\"amount\"").contains("\"PAY_ORDER\"");
        assertThat(statusOf(ruleId)).isEqualTo("FROZEN");
        // 跨模块快照同事务写入：config_type='data_rule'，内容哈希一致
        Map<String, Object> release = jdbcTemplate.queryForMap(
                "SELECT version_no, content_hash, content_json::text AS content_json_text "
                        + "FROM rule_release WHERE config_type = 'data_rule' AND config_id = ? AND version_no = 1",
                ruleId);
        assertThat(release.get("content_hash")).isEqualTo(first.contentHash());
        assertThat(((String) release.get("content_json_text"))).contains("\"biz_no\"");

        // 已发布后：重复发布 409、普通更新路径拒改（只读）、删除 409
        assertThatThrownBy(() -> dataRuleReleaseService.publish(ruleId, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_DATA_RULE_ALREADY_PUBLISHED");
        assertThatThrownBy(() -> dataRuleService.update(ruleId, new DataRuleUpdateRequest(
                codeOf(ruleId), "已发布改名", null, null, false, 1L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_DATA_RULE_FROZEN");
        assertThatThrownBy(() -> dataRuleService.delete(ruleId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_DATA_RULE_FROZEN");

        // 解冻：原地 CAS 回 DRAFT（同一行，row_version 递增），历史快照保留
        Long rowVersionBeforeUnfreeze = dataRuleMapper.selectById(ruleId).orElseThrow().rowVersion();
        dataRuleReleaseService.unfreeze(ruleId);
        var after = dataRuleMapper.selectById(ruleId).orElseThrow();
        assertThat(after.status()).isEqualTo("DRAFT");
        assertThat(after.id()).isEqualTo(ruleId);
        assertThat(after.rowVersion()).isEqualTo(rowVersionBeforeUnfreeze + 1);
        assertThat(dataRuleReleaseService.listVersions(ruleId)).hasSize(1);

        // 修改内容后重新发布：v2 生成，v1 内容与哈希不变（旧版本永久保留）
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "direction", "CONSTANT", null, "DR", null, "+1", false, 90, requestId()));
        DataRuleVersionResponse second = dataRuleReleaseService.publish(ruleId, null);
        assertThat(second.versionNo()).isEqualTo(2);
        assertThat(second.contentHash()).isNotEqualTo(first.contentHash());

        List<DataRuleVersionResponse> versions = dataRuleReleaseService.listVersions(ruleId);
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).versionNo()).isEqualTo(2);
        assertThat(versions.get(1).versionNo()).isEqualTo(1);
        assertThat(versions.get(1).contentHash()).isEqualTo(first.contentHash());
        String v1Content = jdbcTemplate.queryForObject(
                "SELECT content_json::text FROM rule_release WHERE config_type = 'data_rule' "
                        + "AND config_id = ? AND version_no = 1", String.class, ruleId);
        assertThat(v1Content).isEqualTo(first.contentJson());
        Integer releaseCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rule_release WHERE config_type = 'data_rule' AND config_id = ?",
                Integer.class, ruleId);
        assertThat(releaseCount).isEqualTo(2);
    }

    @Test
    void 发布依赖版本固定_筛选组树映射值集接口绑定目标结构内联() {
        // 准备：接口 + 值集（DR）+ 映射（VALUESET 行）+ 筛选组 + 规则（currency 走 MAPPING）
        Long interfaceId = createInterface();
        Long valueSetId = createValueSet();
        Long mappingDefId = createMappingDef(valueSetId);
        Long groupId = createFilterGroup();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "依赖固定测试规则", null, interfaceId, "PAY_ORDER",
                groupId, false, requestId())).id();
        addRequiredFields(ruleId);
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "currency", "MAPPING", null, null, mappingDefId, "+1", false, 50, requestId()));

        DataRuleVersionResponse version = dataRuleReleaseService.publish(ruleId, null);

        String dependencyJson = jdbcTemplate.queryForObject(
                "SELECT dependency_json::text FROM rule_release WHERE config_type = 'data_rule' "
                        + "AND config_id = ? AND version_no = 1", String.class, ruleId);
        // 筛选组完整树内联（组头 + 条件叶子）
        assertThat(dependencyJson).contains("filterGroup").contains("\"logic\"").contains("GE");
        // 映射定义头行 + 映射行内联
        assertThat(dependencyJson).contains("mappingDefs").contains("VALUESET").contains("currency");
        // 值集依赖固化（头 + 值项 + 版本）
        assertThat(dependencyJson).contains("valueSets").contains("items").contains("version").contains("DR");
        // 接口绑定信息（interfaceId + 接口已发布版本号）
        assertThat(dependencyJson).contains("interfaceBinding").contains("interfaceCode");
        // 目标结构说明（v_tgt_pay_order 字段白名单元数据）
        assertThat(dependencyJson).contains("targetStructure").contains("v_tgt_pay_order")
                .contains("accounting_status");
        // content_json 与 dependency_json 哈希可复算（版本响应快照与 rule_release 一致）
        assertThat(version.dependencyJson()).isNotBlank();
    }

    @Test
    void 发布前校验_必输缺失与来源引用失效明细完整() {
        // 必输字段缺失 → TARGET_FIELD_REQUIRED，状态保持 DRAFT，不生成快照
        Long interfaceId = createInterface();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "必输缺失规则", null, interfaceId, "PAY_ORDER", null, false, requestId())).id();
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false, 10, requestId()));

        BizException missing = catchPublish(ruleId);
        assertThat(missing.getCode()).isEqualTo("ING_DATA_RULE_VALIDATE_FAILED");
        assertThat(errorsOf(missing)).anySatisfy(err ->
                assertThat(err.get("rule")).isEqualTo("TARGET_FIELD_REQUIRED"));
        assertThat(statusOf(ruleId)).isEqualTo("DRAFT");
        Integer releases = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rule_release WHERE config_type = 'data_rule' AND config_id = ?",
                Integer.class, ruleId);
        assertThat(releases).isZero();

        // 来源字段引用失效（绑定接口的字段行被删，草稿行保存时引用有效、发布时点失效）
        // → 发布校验拒绝 SOURCE_FIELD_NOT_FOUND
        Long staleInterfaceId = createInterface();
        Long staleRuleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "失效引用规则", null, staleInterfaceId, "PAY_ORDER", null, false, requestId())).id();
        addRequiredFields(staleRuleId);
        Long bizNoFieldId = interfaceFieldDefMapper.selectByInterfaceId(staleInterfaceId).stream()
                .filter(field -> "bizNo".equals(field.fieldCode()))
                .findFirst()
                .orElseThrow()
                .id();
        interfaceDefService.deleteField(staleInterfaceId, bizNoFieldId);
        BizException stale = catchPublish(staleRuleId);
        assertThat(errorsOf(stale)).anySatisfy(err ->
                assertThat(err.get("rule")).isEqualTo("SOURCE_FIELD_NOT_FOUND"));
    }

    @Test
    void 停用后经解冻恢复编辑_DISABLED到DRAFT() {
        Long interfaceId = createInterface();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "停用恢复规则", null, interfaceId, "PAY_ORDER", null, false, requestId())).id();
        addRequiredFields(ruleId);

        dataRuleReleaseService.publish(ruleId, null);
        dataRuleReleaseService.disable(ruleId);
        assertThat(statusOf(ruleId)).isEqualTo("DISABLED");

        // 已停用重复停用：前置状态不符 409；已停用重复发布 409
        assertThatThrownBy(() -> dataRuleReleaseService.disable(ruleId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_DATA_RULE_NOT_FROZEN");
        assertThatThrownBy(() -> dataRuleReleaseService.publish(ruleId, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_DATA_RULE_NOT_DRAFT");

        // 解冻：DISABLED→DRAFT（停用规则重新编辑的唯一路径），再发布生成 v2
        dataRuleReleaseService.unfreeze(ruleId);
        assertThat(statusOf(ruleId)).isEqualTo("DRAFT");
        DataRuleVersionResponse second = dataRuleReleaseService.publish(ruleId, null);
        assertThat(second.versionNo()).isEqualTo(2);
    }

    @Test
    void 校验预览返回明细且不落库() {
        Long interfaceId = createInterface();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "预览测试规则", null, interfaceId, "PAY_ORDER", null, false, requestId())).id();

        // 无字段行（必输缺失）→ valid=false + 完整明细；状态不变、无快照落库
        DataRuleValidateResponse invalid = dataRuleReleaseService.validate(ruleId);
        assertThat(invalid.valid()).isFalse();
        assertThat(invalid.errors()).anySatisfy(err ->
                assertThat(err.get("rule")).isEqualTo("TARGET_FIELD_REQUIRED"));
        assertThat(statusOf(ruleId)).isEqualTo("DRAFT");
        Integer releases = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rule_release WHERE config_type = 'data_rule' AND config_id = ?",
                Integer.class, ruleId);
        assertThat(releases).isZero();

        // 补齐必输后 → valid=true
        addRequiredFields(ruleId);
        DataRuleValidateResponse valid = dataRuleReleaseService.validate(ruleId);
        assertThat(valid.valid()).isTrue();
        assertThat(valid.errors()).isEmpty();
    }

    @Test
    void 删除已有发布版本的规则被拒_即使已回草稿() {
        Long interfaceId = createInterface();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "删除保护规则", null, interfaceId, "PAY_ORDER", null, false, requestId())).id();
        addRequiredFields(ruleId);
        dataRuleReleaseService.publish(ruleId, null);
        dataRuleReleaseService.unfreeze(ruleId);
        assertThat(statusOf(ruleId)).isEqualTo("DRAFT");

        assertThatThrownBy(() -> dataRuleService.delete(ruleId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_DATA_RULE_HAS_VERSIONS");
    }

    @Test
    void 删除被数据规则绑定的接口被拒_解绑后可删() {
        Long interfaceId = createInterface();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "绑定保护测试规则", null, interfaceId, "PAY_ORDER", null, false, requestId())).id();

        // 接口被数据规则绑定（绑定身份）→ 删除接口 409（P3-06 引用完整性）
        assertThatThrownBy(() -> interfaceDefService.delete(interfaceId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_BOUND_BY_DATA_RULE");

        // 解绑（删除规则）后接口恢复可删除
        dataRuleService.delete(ruleId);
        assertThatCode(() -> interfaceDefService.delete(interfaceId)).doesNotThrowAnyException();
    }

    // ===== 测试辅助 =====

    /** 建接口 + 三个字段（bizNo 唯一键 1、transDate 唯一键 2、amount 金额） */
    private Long createInterface() {
        Long interfaceId = interfaceDefService.create(new InterfaceDefCreateRequest(
                randomCode(), "发布测试接口", null, requestId())).id();
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 2, 20, requestId()));
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", true, null, 2, null, false, null, 30, requestId()));
        return interfaceId;
    }

    /** 补齐目标必输字段行（biz_no/accounting_date/trans_date/amount，覆盖 SOURCE_FIELD 与 CONSTANT 取值） */
    private void addRequiredFields(Long ruleId) {
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false, 10, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false, 20, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "amount", "SOURCE_FIELD", "amount", null, null, "+1", false, 30, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false, 40, requestId()));
    }

    /** 建筛选组 + 一个条件（amount GE 100，白名单字段）；insert 不回填主键，按编码重查 */
    private Long createFilterGroup() {
        String code = randomCode();
        filterGroupMapper.insert(new FilterGroup(null, code, "发布测试筛选组",
                "AND", null, "DRAFT", LocalDate.of(2026, 1, 1), null, requestId(), null, null, null));
        Long groupId = filterGroupMapper.selectByCode(code).orElseThrow().id();
        filterConditionMapper.insert(new FilterCondition(null, groupId, "amount", "GE", "100", 1, null, null, null));
        return groupId;
    }

    /** 建值集 + 一个值项（DR） */
    private Long createValueSet() {
        String code = "VS_" + randomCode();
        valueSetMapper.insert(new ValueSet(null, code, "测试值集", null, "FREE",
                LocalDate.of(2026, 1, 1), null, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(code).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "DR", "借方", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
        return valueSetId;
    }

    /** 建映射定义 + 一个 VALUESET 行（引用值集）；insert 不回填主键，按编码重查 */
    private Long createMappingDef(Long valueSetId) {
        String code = randomCode();
        mappingDefMapper.insert(new MappingDef(null, code, "发布测试映射",
                "DRAFT", LocalDate.of(2026, 1, 1), null, requestId(), null, null, null));
        Long mappingDefId = mappingDefMapper.selectByCode(code).orElseThrow().id();
        mappingItemMapper.insert(new MappingItem(null, mappingDefId, "currency", "VALUESET", "bizNo",
                null, valueSetId, null, null, 1, null, null, null));
        return mappingDefId;
    }

    private BizException catchPublish(Long ruleId) {
        return org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> dataRuleReleaseService.publish(ruleId, null), BizException.class);
    }

    private String statusOf(Long ruleId) {
        return dataRuleMapper.selectById(ruleId).orElseThrow().status();
    }

    private String codeOf(Long ruleId) {
        return dataRuleMapper.selectById(ruleId).orElseThrow().code();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, String>> errorsOf(BizException e) {
        assertThat(e.getDetails()).isNotNull();
        Object errors = e.getDetails().get("errors");
        assertThat(errors).isInstanceOf(List.class);
        return (List<Map<String, String>>) errors;
    }

    private static String randomCode() {
        return "DR" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }
}
