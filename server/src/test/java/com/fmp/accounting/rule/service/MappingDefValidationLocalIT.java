package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.api.MappingDefCreateRequest;
import com.fmp.accounting.rule.api.MappingItemCreateRequest;
import com.fmp.accounting.rule.api.MappingValidationError;
import com.fmp.accounting.rule.domain.MappingItem;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 映射保存校验集成测试（P2-13，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code MAPPING_VALIDATE_IT_LOCAL=true} 启用。
 *
 * <p>覆盖：来源缺失（SOURCE/CONSTANT/VALUESET/CONCAT）返回 422 明细、重复目标列 422、
 * 有效期 from&lt;=to 与倒置 400、{@code /validate} 只校验不落库并返回命中明细。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.rule.service.MappingDefValidationLocalIT#isLocalPgEnabled",
        disabledReason = "未设置 MAPPING_VALIDATE_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class MappingDefValidationLocalIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("MAPPING_VALIDATE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
    }

    @Autowired
    private MappingDefService mappingDefService;

    @Autowired
    private MappingItemMapper mappingItemMapper;

    @Test
    void SOURCE缺sourceField返回422明细() {
        Long mappingId = createMapping();

        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SOURCE", null, null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_ITEM_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err -> {
                        assertThat(err.itemId()).isNull();
                        assertThat(err.targetField()).isEqualTo("amount");
                        assertThat(err.rule()).isEqualTo("SOURCE_FIELD_REQUIRED");
                    });
                });
    }

    @Test
    void CONSTANT与VALUESET与CONCAT缺字段返回422明细() {
        Long mappingId = createMapping();

        // CONSTANT 缺 constantValue
        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "currency", "CONSTANT", null, null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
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
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err.rule()).isEqualTo("VALUE_SET_REQUIRED"));
                });

        // CONCAT 缺 sourceField 与 concatOrder：同一行汇总两条错误
        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "biz_no", "CONCAT", null, null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(errorsOf(be))
                            .anySatisfy(err -> assertThat(err.rule()).isEqualTo("SOURCE_FIELD_REQUIRED"));
                    assertThat(errorsOf(be))
                            .anySatisfy(err -> assertThat(err.rule()).isEqualTo("CONCAT_ORDER_REQUIRED"));
                });
    }

    @Test
    void 同一映射内目标字段重复返回422() {
        Long mappingId = createMapping();
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SOURCE", "pay_amount", null, null, null, null, null));

        assertThatThrownBy(() -> mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SOURCE", "other_amount", null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_ITEM_TARGET_FIELD_DUPLICATED");
                    assertThat(errorsOf(be)).anySatisfy(err -> {
                        assertThat(err.rule()).isEqualTo("TARGET_FIELD_DUPLICATED");
                        assertThat(err.targetField()).isEqualTo("amount");
                    });
                });
    }

    @Test
    void 有效期倒置返回400() {
        assertThatThrownBy(() -> mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "有效期倒置",
                LocalDate.of(2027, 1, 1), LocalDate.of(2026, 1, 1))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_INVALID_PERIOD");
                });
    }

    @Test
    void 有效期起始等于结束按空区间拒绝400() {
        assertThatThrownBy(() -> mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "单日区间映射",
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 1))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getCode()).isEqualTo("RULE_MAPPING_INVALID_PERIOD");
                });
    }

    @Test
    void validate端点返回命中明细且不落库() {
        Long mappingId = createMapping();
        // 直插一条 SOURCE 缺 sourceField 的非法行（保存路径会拦，这里绕过以验证 /validate 只读检查）
        mappingItemMapper.insert(new MappingItem(null, mappingId, "amount", "SOURCE",
                null, null, null, null, null, 0, null, null, null));

        var result = mappingDefService.validate(mappingId);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anySatisfy(err -> {
            assertThat(err.itemId()).isNotNull();
            assertThat(err.targetField()).isEqualTo("amount");
            assertThat(err.rule()).isEqualTo("SOURCE_FIELD_REQUIRED");
        });
        // 只校验不落库：非法行仍保留原样
        assertThat(mappingItemMapper.selectByMappingId(mappingId)).hasSize(1);
    }

    @Test
    void validate端点对合法映射返回通过() {
        Long mappingId = createMapping();
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "amount", "SOURCE", "pay_amount", null, null, null, null, 10));

        var result = mappingDefService.validate(mappingId);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
    }

    private Long createMapping() {
        return mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "校验测试映射", LocalDate.of(2026, 1, 1), null)).id();
    }

    @SuppressWarnings("unchecked")
    private static List<MappingValidationError> errorsOf(BizException e) {
        assertThat(e.getDetails()).isNotNull();
        Object errors = e.getDetails().get("errors");
        assertThat(errors).isInstanceOf(List.class);
        return (List<MappingValidationError>) errors;
    }

    private static String randomCode() {
        return "VAL_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }
}
