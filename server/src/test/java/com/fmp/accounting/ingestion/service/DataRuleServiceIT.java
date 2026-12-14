package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.api.DataRuleCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldResponse;
import com.fmp.accounting.ingestion.api.DataRuleFieldUpdateRequest;
import com.fmp.accounting.ingestion.api.DataRuleResponse;
import com.fmp.accounting.ingestion.api.DataRuleUpdateRequest;
import com.fmp.accounting.ingestion.api.InterfaceDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefCreateRequest;
import com.fmp.accounting.rule.infra.MappingDefMapper;
import com.fmp.accounting.rule.service.MappingDefService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestDb;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 数据规则 CRUD + 字段传递行集成测试（P3-06，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev_p310}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code DATA_RULE_IT_LOCAL=true} 启用。
 *
 * <p>Flyway 保持 enabled：启动时对本地库补跑 V18__data_rule.sql，
 * 迁移可执行性与唯一/部分唯一索引由真实库兜底。
 *
 * <p>数据隔离：每个用例用随机编码前缀创建接口/规则/映射，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.DataRuleServiceIT#isLocalPgEnabled",
        disabledReason = "未设置 DATA_RULE_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class DataRuleServiceIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("DATA_RULE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        // 保持 Flyway enabled：真实库补跑 V18，迁移可执行性由本测试兜底
    }

    @Autowired
    private DataRuleService dataRuleService;

    @Autowired
    private InterfaceDefService interfaceDefService;

    @Autowired
    private MappingDefService mappingDefService;

    @Autowired
    private MappingDefMapper mappingDefMapper;

    @Test
    void 字段配置保存与读取_三种取值方式() {
        Long interfaceId = createInterface();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "保存读取测试规则", null, interfaceId, "PAY_ORDER",
                null, true, requestId())).id();

        // 三种取值方式各一行：SOURCE_FIELD/CONSTANT/MAPPING
        Long mappingDefId = createMappingDef();
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false, 10, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "amount", "SOURCE_FIELD", "amount", null, null, "-1", false, 20, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false, 30, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "currency", "MAPPING", null, null, mappingDefId, "+1", false, 40, requestId()));

        List<DataRuleFieldResponse> fields = dataRuleService.listFields(ruleId);
        assertThat(fields).hasSize(4);
        // 按显示顺序、目标字段升序（Mapper 查询序）
        assertThat(fields.stream().map(DataRuleFieldResponse::targetField).toList())
                .containsExactly("biz_no", "amount", "accounting_date", "currency");
        assertThat(fields.get(1).symbol()).isEqualTo("-1");
        assertThat(fields.get(1).sourceFieldCode()).isEqualTo("amount");
        assertThat(fields.get(3).mappingDefId()).isEqualTo(mappingDefId);

        // 更新字段行：乐观锁生效、符号/旗标可调
        DataRuleFieldResponse amountRow = fields.get(1);
        DataRuleFieldResponse updated = dataRuleService.updateField(ruleId, amountRow.id(),
                new DataRuleFieldUpdateRequest("amount", "SOURCE_FIELD", "amount", null, null,
                        "+1", true, 25, amountRow.rowVersion()));
        assertThat(updated.symbol()).isEqualTo("+1");
        assertThat(updated.updateFlag()).isTrue();
        assertThat(updated.displayOrder()).isEqualTo(25);

        // 删除字段行
        dataRuleService.deleteField(ruleId, fields.get(3).id());
        assertThat(dataRuleService.listFields(ruleId)).hasSize(3);
    }

    @Test
    void 绑定身份不可变_更新后接口与目标类型保持() {
        Long interfaceId = createInterface();
        Long otherInterfaceId = createInterface();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "绑定身份测试规则", null, interfaceId, "PAY_ORDER",
                null, false, requestId())).id();

        // 更新仅含可变内容（名称/描述/筛选门控/更新方式），不含绑定身份——结构上不可改
        DataRuleResponse updated = dataRuleService.update(ruleId, new DataRuleUpdateRequest(
                codeOf(ruleId), "改名后的规则", "更新描述", null, true, 0L));
        assertThat(updated.interfaceId()).isEqualTo(interfaceId);
        assertThat(updated.targetType()).isEqualTo("PAY_ORDER");
        assertThat(updated.updateExisting()).isTrue();

        // 其他接口的绑定不受影响（create 新规则绑其他接口正常，避免误读为可改）
        DataRuleResponse other = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "其他接口规则", null, otherInterfaceId, "PAY_ORDER",
                null, false, requestId()));
        assertThat(other.interfaceId()).isEqualTo(otherInterfaceId);
    }

    @Test
    void 字段行校验_非法引用与相容性明细完整() {
        Long interfaceId = createInterface();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "校验明细测试规则", null, interfaceId, "PAY_ORDER",
                null, false, requestId())).id();

        // 目标字段不在 filter_field_meta 白名单
        assertThat(catchFieldError(ruleId, field("not_a_field", "SOURCE_FIELD", "bizNo", null, null, "+1", false)))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("TARGET_FIELD_NOT_ALLOWED"));
        // 来源字段不在绑定接口字段定义
        assertThat(catchFieldError(ruleId, field("biz_no", "SOURCE_FIELD", "nope", null, null, "+1", false)))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("SOURCE_FIELD_NOT_FOUND"));
        // 类型不相容：DECIMAL 来源 → CHAR 目标（DECIMAL→NUMBER/CHAR 一律拒绝）
        assertThat(catchFieldError(ruleId, field("biz_no", "SOURCE_FIELD", "amount", null, null, "+1", false)))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("SOURCE_TARGET_TYPE_INCOMPATIBLE"));
        // CONSTANT 不可按目标类型解析（DECIMAL 目标配非法常数）
        assertThat(catchFieldError(ruleId, field("amount", "CONSTANT", null, "abc", null, "+1", false)))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("CONSTANT_VALUE_UNPARSABLE"));
        // MAPPING 映射不存在
        assertThat(catchFieldError(ruleId, field("currency", "MAPPING", null, null, 999999L, "+1", false)))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("MAPPING_NOT_FOUND"));
        // 符号 -1 仅 DECIMAL 目标
        assertThat(catchFieldError(ruleId, field("biz_no", "CONSTANT", null, "B001", null, "-1", false)))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("SYMBOL_NOT_ALLOWED"));
        // update_flag 联动：规则 updateExisting=false 时不可配
        assertThat(catchFieldError(ruleId, field("biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", true)))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("UPDATE_FLAG_NOT_ALLOWED"));
        // SOURCE_FIELD 缺来源字段
        assertThat(catchFieldError(ruleId, field("biz_no", "SOURCE_FIELD", null, null, null, "+1", false)))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("SOURCE_FIELD_REQUIRED"));
    }

    @Test
    void 字段行唯一冲突_目标字段与来源字段编码() {
        Long interfaceId = createInterface();
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "唯一冲突测试规则", null, interfaceId, "PAY_ORDER",
                null, false, requestId())).id();
        dataRuleService.addField(ruleId, field("biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false));

        // 目标字段同规则内唯一
        assertThatThrownBy(() -> dataRuleService.addField(ruleId,
                field("biz_no", "CONSTANT", null, "B002", null, "+1", false)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_DATA_RULE_FIELD_TARGET_DUPLICATED");
        // SOURCE_FIELD 来源字段编码同规则内唯一（部分唯一索引兜底）
        assertThatThrownBy(() -> dataRuleService.addField(ruleId,
                field("amount", "SOURCE_FIELD", "bizNo", null, null, "+1", false)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_DATA_RULE_FIELD_SOURCE_DUPLICATED");
    }

    @Test
    void 创建幂等与编码冲突() {
        Long interfaceId = createInterface();
        String code = randomCode();
        String reqId = requestId();
        DataRuleResponse first = dataRuleService.create(new DataRuleCreateRequest(
                code, "幂等测试规则", null, interfaceId, "PAY_ORDER", null, false, reqId));
        // 同 requestId 重放返回首次创建结果
        DataRuleResponse replay = dataRuleService.create(new DataRuleCreateRequest(
                code, "幂等测试规则改名", null, interfaceId, "PAY_ORDER", null, false, reqId));
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(replay.name()).isEqualTo("幂等测试规则");

        // 同 code 不同 requestId → 409
        assertThatThrownBy(() -> dataRuleService.create(new DataRuleCreateRequest(
                code, "冲突规则", null, interfaceId, "PAY_ORDER", null, false, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_DATA_RULE_CODE_DUPLICATED");

        // 绑定接口不存在 → 404
        assertThatThrownBy(() -> dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "缺接口规则", null, 999999L, "PAY_ORDER", null, false, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_NOT_FOUND");
    }

    // ===== 测试辅助 =====

    /** 建接口 + 三个字段（bizNo 唯一键 1、transDate 唯一键 2、amount 金额），字段类型覆盖 CHAR/DATE/DECIMAL */
    private Long createInterface() {
        Long interfaceId = interfaceDefService.create(new InterfaceDefCreateRequest(
                randomCode(), "数据规则测试接口", null, requestId())).id();
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 2, 20, requestId()));
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", true, null, 2, null, false, null, 30, requestId()));
        return interfaceId;
    }

    /** 建映射定义（V12 mapping_def 头，DRAFT） */
    private Long createMappingDef() {
        var def = mappingDefService.create(new com.fmp.accounting.rule.api.MappingDefCreateRequest(
                randomCode(), "数据规则测试映射", LocalDate.of(2026, 1, 1), null, requestId()));
        assertThat(mappingDefMapper.selectById(def.id())).isPresent();
        return def.id();
    }

    private DataRuleFieldCreateRequest field(String targetField, String sourceType, String sourceFieldCode,
                                             String constantValue, Long mappingDefId, String symbol,
                                             boolean updateFlag) {
        return new DataRuleFieldCreateRequest(targetField, sourceType, sourceFieldCode,
                constantValue, mappingDefId, symbol, updateFlag, 10, requestId());
    }

    private List<Map<String, String>> catchFieldError(Long ruleId, DataRuleFieldCreateRequest request) {
        BizException e = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> dataRuleService.addField(ruleId, request), BizException.class);
        assertThat(e.getCode()).isEqualTo("ING_DATA_RULE_FIELD_INVALID");
        assertThat(e.getDetails()).isNotNull();
        Object errors = e.getDetails().get("errors");
        assertThat(errors).isInstanceOf(List.class);
        @SuppressWarnings("unchecked")
        List<Map<String, String>> list = (List<Map<String, String>>) errors;
        return list;
    }

    private String codeOf(Long ruleId) {
        return dataRuleService.get(ruleId).code();
    }

    // ===== 列表排序契约（ADR-0010，真实 PG 排序结果断言）=====

    @Test
    void 列表排序白名单升降序与默认序() {
        Long interfaceId = createInterface();
        String prefix = "DRS_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String codeA = prefix + "_A";
        String codeB = prefix + "_B";
        String codeC = prefix + "_C";
        // 编码序与名称序刻意错开：编码升序 A,B,C；名称（CC,BB,AA）对应 A,B,C
        dataRuleService.create(new DataRuleCreateRequest(codeA, "CC", null, interfaceId, "PAY_ORDER", null, true, requestId()));
        dataRuleService.create(new DataRuleCreateRequest(codeB, "BB", null, interfaceId, "PAY_ORDER", null, true, requestId()));
        dataRuleService.create(new DataRuleCreateRequest(codeC, "AA", null, interfaceId, "PAY_ORDER", null, true, requestId()));

        var pageRequest = new com.fmp.accounting.shared.api.PageRequest();
        pageRequest.setPage(1);
        pageRequest.setPageSize(50);

        // 全空 = 默认编码序（与未引入排序参数前一致）
        assertThat(dataRuleService.page(prefix, null, null, null, pageRequest).list())
                .extracting(DataRuleResponse::code).containsExactly(codeA, codeB, codeC);

        // 编码/名称升降序（名称序与编码序错开，证明排序确实生效）
        assertThat(dataRuleService.page(prefix, null, "code", "desc", pageRequest).list())
                .extracting(DataRuleResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(dataRuleService.page(prefix, null, "name", "asc", pageRequest).list())
                .extracting(DataRuleResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(dataRuleService.page(prefix, null, "name", "desc", pageRequest).list())
                .extracting(DataRuleResponse::code).containsExactly(codeA, codeB, codeC);

        // 更新时间升/降序（并列时间次序不保证，断言整体有序）
        assertThat(dataRuleService.page(prefix, null, "updatedAt", "asc", pageRequest).list())
                .extracting(DataRuleResponse::updatedAt).isSorted();
        assertThat(dataRuleService.page(prefix, null, "updatedAt", "desc", pageRequest).list())
                .extracting(DataRuleResponse::updatedAt)
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());

        // 白名单外值失败安全：落入默认编码序
        assertThat(dataRuleService.page(prefix, null, "bogus", "desc", pageRequest).list())
                .extracting(DataRuleResponse::code).containsExactly(codeA, codeB, codeC);
    }

    private static String randomCode() {
        return "DR_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }
}
