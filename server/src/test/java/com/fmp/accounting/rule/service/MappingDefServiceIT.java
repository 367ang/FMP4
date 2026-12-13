package com.fmp.accounting.rule.service;

import com.fmp.accounting.shared.support.TestDb;

import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.rule.api.MappingDefCreateRequest;
import com.fmp.accounting.rule.api.MappingDefResponse;
import com.fmp.accounting.rule.api.MappingDefUpdateRequest;
import com.fmp.accounting.rule.api.MappingItemCreateRequest;
import com.fmp.accounting.rule.api.MappingItemUpdateRequest;
import com.fmp.accounting.rule.api.MappingValidationError;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 映射定义头/行 CRUD + 取值方式联动校验集成测试（P2-12，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code MAPPING_IT_LOCAL=true} 启用。
 *
 * <p>Flyway 保持 enabled：启动时对本地库补跑 V12__mapping_def.sql，
 * 迁移可执行性与唯一约束由真实库兜底。
 *
 * <p>数据隔离：每个用例用随机编码前缀插入少量映射定义/值集，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.rule.service.MappingDefServiceIT#isLocalPgEnabled",
        disabledReason = "未设置 MAPPING_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class MappingDefServiceIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("MAPPING_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        // 保持 Flyway enabled：真实库补跑 V12，迁移可执行性由本测试兜底
    }

    @Autowired
    private MappingDefService mappingDefService;

    @Autowired
    private ValueSetMapper valueSetMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 同一requestId重放返回首次创建结果() {
        String requestId = "it-" + UUID.randomUUID();
        String code = randomCode();
        var request = new MappingDefCreateRequest(
                code, "幂等映射", LocalDate.of(2026, 1, 1), null, requestId);

        var first = mappingDefService.create(request);
        var replayed = mappingDefService.create(request);

        assertThat(replayed.id()).isEqualTo(first.id());
        assertThat(replayed.code()).isEqualTo(code);
        assertThat(replayed.rowVersion()).isEqualTo(0L);
    }

    @Test
    void 映射头创建读取更新删除() {
        var created = mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "付款单映射", LocalDate.of(2026, 1, 1), null, requestId()));
        assertThat(created.id()).isNotNull();
        assertThat(created.status()).isEqualTo("DRAFT");
        assertThat(created.rowVersion()).isEqualTo(0L);

        var fetched = mappingDefService.get(created.id());
        assertThat(fetched.code()).isEqualTo(created.code());
        assertThat(fetched.name()).isEqualTo("付款单映射");

        var updated = mappingDefService.update(created.id(), new MappingDefUpdateRequest(
                created.code(), "付款单映射（改）",
                LocalDate.of(2026, 1, 1), null, 0L));
        assertThat(updated.name()).isEqualTo("付款单映射（改）");
        assertThat(updated.rowVersion()).isEqualTo(1L);

        mappingDefService.delete(created.id());
        assertThatThrownBy(() -> mappingDefService.get(created.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_MAPPING_NOT_FOUND");
    }

    @Test
    void 映射行增删改查全链路() {
        Long mappingId = createMapping();

        assertThat(mappingDefService.listItems(mappingId)).isEmpty();

        var created = mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SOURCE", "pay_amount", null, null, null, null, 10));
        assertThat(created.id()).isNotNull();
        assertThat(created.mappingId()).isEqualTo(mappingId);
        assertThat(created.valueMethod()).isEqualTo("SOURCE");
        assertThat(created.sourceField()).isEqualTo("pay_amount");
        assertThat(created.constantValue()).isNull();
        assertThat(created.displayOrder()).isEqualTo(10);
        assertThat(created.rowVersion()).isEqualTo(0L);

        assertThat(mappingDefService.listItems(mappingId)).hasSize(1);

        var updated = mappingDefService.updateItem(mappingId, created.id(), new MappingItemUpdateRequest(
                "amount", "CONSTANT", null, "100.00", null, null, null, 20, 0L));
        assertThat(updated.valueMethod()).isEqualTo("CONSTANT");
        assertThat(updated.constantValue()).isEqualTo("100.00");
        assertThat(updated.sourceField()).isNull();
        assertThat(updated.displayOrder()).isEqualTo(20);
        assertThat(updated.rowVersion()).isEqualTo(1L);

        mappingDefService.deleteItem(mappingId, created.id());
        assertThat(mappingDefService.listItems(mappingId)).isEmpty();
    }

    @Test
    void 取值方式与对应字段联动校验() {
        Long mappingId = createMapping();

        // SOURCE 缺 sourceField
        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SOURCE", null, null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_ITEM_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err -> {
                        assertThat(err.targetField()).isEqualTo("amount");
                        assertThat(err.rule()).isEqualTo("SOURCE_FIELD_REQUIRED");
                    });
                });

        // CONSTANT 缺 constantValue
        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "currency", "CONSTANT", null, null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_ITEM_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err.rule()).isEqualTo("CONSTANT_VALUE_REQUIRED"));
                });

        // VALUESET 缺 valueSetId
        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "direction", "VALUESET", null, null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_ITEM_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err.rule()).isEqualTo("VALUE_SET_REQUIRED"));
                });

        // CONCAT 缺 concatOrder
        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "biz_no", "CONCAT", "prefix", null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_ITEM_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err.rule()).isEqualTo("CONCAT_ORDER_REQUIRED"));
                });

        // 非法取值方式
        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SCRIPT", "pay_amount", null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_ITEM_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err.rule()).isEqualTo("VALUE_METHOD_INVALID"));
                });
    }

    @Test
    void valueSetId存在性校验() {
        Long mappingId = createMapping();

        // 不存在的值集 ID
        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "direction", "VALUESET", null, null, 99999999L, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_ITEM_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err.rule()).isEqualTo("VALUE_SET_NOT_FOUND"));
                });

        // 真实值集：VALUESET 可保存
        Long valueSetId = createValueSet();
        var created = mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "direction", "VALUESET", null, null, valueSetId, null, null, null));
        assertThat(created.valueSetId()).isEqualTo(valueSetId);
        assertThat(created.sourceField()).isNull();
        assertThat(created.constantValue()).isNull();
    }

    @Test
    void 同一映射内目标字段唯一约束() {
        Long mappingId = createMapping();
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SOURCE", "pay_amount", null, null, null, null, null));

        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SOURCE", "other_amount", null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_MAPPING_ITEM_TARGET_FIELD_DUPLICATED");
    }

    @Test
    void 冻结后update被拒409() {
        String code = randomCode();
        Long mappingId = mappingDefService.create(new MappingDefCreateRequest(
                code, "测试映射", LocalDate.of(2026, 1, 1), null, requestId())).id();
        // 映射冻结走 rule_release 专用端点，此处直置 FROZEN 模拟冻结态（内容不可变）
        jdbcTemplate.update("UPDATE mapping_def SET status = 'FROZEN' WHERE id = ?", mappingId);

        assertThatThrownBy(() -> mappingDefService.update(mappingId, new MappingDefUpdateRequest(
                code, "冻结后改名", LocalDate.of(2026, 1, 1), null, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_MAPPING_FROZEN");
    }

    @Test
    void 冻结后子资源映射行增删改被拒409() {
        Long mappingId = createMapping();
        var item = mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SOURCE", "pay_amount", null, null, null, null, 10));
        // 映射冻结走 rule_release 专用端点，此处直置 FROZEN 模拟冻结态（内容不可变）
        jdbcTemplate.update("UPDATE mapping_def SET status = 'FROZEN' WHERE id = ?", mappingId);

        // 子资源操作前校验父对象 DRAFT：FROZEN 后新增/更新/删除映射行一律 409
        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "currency", "CONSTANT", null, "CNY", null, null, null, 20)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_MAPPING_FROZEN");
        assertThatThrownBy(() -> mappingDefService.updateItem(mappingId, item.id(),
                new MappingItemUpdateRequest("amount", "CONSTANT", null, "100.00", null, null, null, 20, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_MAPPING_FROZEN");
        assertThatThrownBy(() -> mappingDefService.deleteItem(mappingId, item.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_MAPPING_FROZEN");
    }

    @Test
    void VALUESET引用停用值集被拒且有效值集通过() {
        Long mappingId = createMapping();

        // 停用值集：effective_to = 今天（[from,to) 语义下当日已失效）
        String expiredCode = randomCode();
        valueSetMapper.insert(new ValueSet(null, expiredCode, "今日停用值集", null, "FREE",
                LocalDate.of(2026, 1, 1), LocalDate.now(), null, null, null, null));
        Long expiredId = valueSetMapper.selectByCode(expiredCode).orElseThrow().id();

        // 新增路径拒绝停用值集
        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "direction", "VALUESET", null, null, expiredId, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_ITEM_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err -> {
                        assertThat(err.targetField()).isEqualTo("direction");
                        assertThat(err.rule()).isEqualTo("VALUE_SET_EXPIRED");
                    });
                });

        // 更新路径同样拒绝停用值集
        var sourceItem = mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SOURCE", "pay_amount", null, null, null, null, null));
        assertThatThrownBy(() -> mappingDefService.updateItem(mappingId, sourceItem.id(),
                new MappingItemUpdateRequest("amount", "VALUESET", null, null, expiredId, null, null, null, 0L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_ITEM_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err.rule()).isEqualTo("VALUE_SET_EXPIRED"));
                });

        // 有效值集：effective_to = 明天（> 今天）允许引用
        String validCode = randomCode();
        valueSetMapper.insert(new ValueSet(null, validCode, "明日到期值集", null, "FREE",
                LocalDate.of(2026, 1, 1), LocalDate.now().plusDays(1), null, null, null, null));
        Long validId = valueSetMapper.selectByCode(validCode).orElseThrow().id();
        var created = mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "currency", "VALUESET", null, null, validId, null, null, null));
        assertThat(created.valueSetId()).isEqualTo(validId);
    }

    private Long createMapping() {
        return mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "测试映射", LocalDate.of(2026, 1, 1), null, requestId())).id();
    }

    // ===== 列表排序契约（ADR-0010，真实 PG 排序结果断言）=====

    @Test
    void 列表排序白名单升降序与默认序() {
        String prefix = "MDS_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String codeA = prefix + "_A";
        String codeB = prefix + "_B";
        String codeC = prefix + "_C";
        // 编码序与名称序刻意错开：编码升序 A,B,C；名称（CC,BB,AA）对应 A,B,C
        mappingDefService.create(new MappingDefCreateRequest(
                codeA, "CC", LocalDate.of(2026, 1, 1), null, requestId()));
        mappingDefService.create(new MappingDefCreateRequest(
                codeB, "BB", LocalDate.of(2026, 1, 1), null, requestId()));
        mappingDefService.create(new MappingDefCreateRequest(
                codeC, "AA", LocalDate.of(2026, 1, 1), null, requestId()));

        var pageRequest = new com.fmp.accounting.shared.api.PageRequest();
        pageRequest.setPage(1);
        pageRequest.setPageSize(50);

        // 全空 = 默认编码序（与未引入排序参数前一致）
        assertThat(mappingDefService.page(prefix, null, null, null, pageRequest).list())
                .extracting(MappingDefResponse::code).containsExactly(codeA, codeB, codeC);

        // 编码/名称升降序（名称序与编码序错开，证明排序确实生效）
        assertThat(mappingDefService.page(prefix, null, "code", "desc", pageRequest).list())
                .extracting(MappingDefResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(mappingDefService.page(prefix, null, "name", "asc", pageRequest).list())
                .extracting(MappingDefResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(mappingDefService.page(prefix, null, "name", "desc", pageRequest).list())
                .extracting(MappingDefResponse::code).containsExactly(codeA, codeB, codeC);

        // 更新时间升/降序（并列时间次序不保证，断言整体有序）
        assertThat(mappingDefService.page(prefix, null, "updatedAt", "asc", pageRequest).list())
                .extracting(MappingDefResponse::updatedAt).isSorted();
        assertThat(mappingDefService.page(prefix, null, "updatedAt", "desc", pageRequest).list())
                .extracting(MappingDefResponse::updatedAt)
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());

        // 白名单外值失败安全：落入默认编码序
        assertThat(mappingDefService.page(prefix, null, "bogus", "desc", pageRequest).list())
                .extracting(MappingDefResponse::code).containsExactly(codeA, codeB, codeC);
    }

    @SuppressWarnings("unchecked")
    private static List<MappingValidationError> errorsOf(BizException e) {
        assertThat(e.getDetails()).isNotNull();
        Object errors = e.getDetails().get("errors");
        assertThat(errors).isInstanceOf(List.class);
        return (List<MappingValidationError>) errors;
    }

    private Long createValueSet() {
        String code = randomCode();
        valueSetMapper.insert(new ValueSet(null, code, "测试值集", null, "FREE",
                null, null, null, null, null, null));
        return valueSetMapper.selectByCode(code).orElseThrow().id();
    }

    private static String randomCode() {
        return "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }
}
