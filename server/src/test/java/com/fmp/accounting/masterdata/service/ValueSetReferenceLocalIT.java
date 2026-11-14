package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.ValueSetCreateRequest;
import com.fmp.accounting.masterdata.api.ValueSetItemCreateRequest;
import com.fmp.accounting.masterdata.api.ValueSetStatusRequest;
import com.fmp.accounting.shared.api.BizException;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 值集引用查询与停用/删除约束集成测试（P2-08，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code VALUE_SET_REF_IT_LOCAL=true} 启用。
 *
 * <p>数据隔离：每个用例用随机编码前缀插入少量值集，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.masterdata.service.ValueSetReferenceLocalIT#isLocalPgEnabled",
        disabledReason = "未设置 VALUE_SET_REF_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class ValueSetReferenceLocalIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("VALUE_SET_REF_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
    }

    @Autowired
    private ValueSetService valueSetService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 无引用值集返回空列表() {
        Long id = createValueSet();
        assertThat(valueSetService.listReferences(id)).isEmpty();
    }

    @Test
    void 被映射引用的值集删除被拒409() {
        Long valueSetId = createValueSet();
        String mappingCode = randomCode();
        Long mappingId = jdbcTemplate.queryForObject(
                "INSERT INTO mapping_def (code, name, status, effective_from) "
                        + "VALUES (?, '引用测试映射', 'DRAFT', CURRENT_DATE) RETURNING id",
                Long.class, mappingCode);
        jdbcTemplate.update(
                "INSERT INTO mapping_item (mapping_id, target_field, value_method, value_set_id, display_order) "
                        + "VALUES (?, 'direction', 'VALUESET', ?, 0)",
                mappingId, valueSetId);

        // 引用查询应返回映射引用方
        assertThat(valueSetService.listReferences(valueSetId))
                .anySatisfy(ref -> {
                    assertThat(ref.objectType()).isEqualTo("MAPPING_DEF");
                    assertThat(ref.objectCode()).isEqualTo(mappingCode);
                });

        assertThatThrownBy(() -> valueSetService.delete(valueSetId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VALUE_SET_REFERENCED");
    }

    @Test
    void 删除无引用值集成功并级联删除值项() {
        Long id = createValueSet();
        valueSetService.addItem(id, new ValueSetItemCreateRequest("IT_ITEM", "值项", null, null, null, null));

        valueSetService.delete(id);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM value_set WHERE id = ?", Long.class, id)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM value_set_item WHERE value_set_id = ?", Long.class, id)).isZero();
    }

    @Test
    void 停用状态迁移成功() {
        Long id = createValueSet();

        var disabled = valueSetService.disable(id, new ValueSetStatusRequest(0));

        assertThat(disabled.effectiveTo()).isEqualTo(LocalDate.now());
        assertThat(disabled.version()).isEqualTo(1);
        LocalDate dbEffectiveTo = jdbcTemplate.queryForObject(
                "SELECT effective_to FROM value_set WHERE id = ?", LocalDate.class, id);
        assertThat(dbEffectiveTo).isEqualTo(LocalDate.now());
    }

    @Test
    void 重复停用被拒() {
        Long id = createValueSet();
        valueSetService.disable(id, new ValueSetStatusRequest(0));

        assertThatThrownBy(() -> valueSetService.disable(id, new ValueSetStatusRequest(1)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VALUE_SET_ALREADY_DISABLED");
    }

    @Test
    void 停用携带过期version被拒() {
        Long id = createValueSet();
        valueSetService.disable(id, new ValueSetStatusRequest(0));

        // 仍以旧版本 0 停用：应版本冲突
        assertThatThrownBy(() -> valueSetService.disable(id, new ValueSetStatusRequest(0)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VALUE_SET_VERSION_CONFLICT");
    }

    @Test
    void 停用不存在的值集返回404() {
        assertThatThrownBy(() -> valueSetService.disable(-1L, new ValueSetStatusRequest(0)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VALUE_SET_NOT_FOUND");
    }

    @Test
    void 启用恢复长期有效() {
        Long id = createValueSet();
        valueSetService.disable(id, new ValueSetStatusRequest(0));

        var enabled = valueSetService.enable(id, new ValueSetStatusRequest(1));

        assertThat(enabled.effectiveTo()).isNull();
        assertThat(enabled.version()).isEqualTo(2);
    }

    private Long createValueSet() {
        return valueSetService.create(new ValueSetCreateRequest(
                randomCode(), "引用约束测试值集", null, "FREE", null, null, "it-" + UUID.randomUUID())).id();
    }

    private static String randomCode() {
        return "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }
}
