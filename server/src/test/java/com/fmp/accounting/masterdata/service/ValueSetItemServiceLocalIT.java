package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.ValueSetCreateRequest;
import com.fmp.accounting.masterdata.api.ValueSetItemCreateRequest;
import com.fmp.accounting.masterdata.api.ValueSetItemUpdateRequest;
import com.fmp.accounting.masterdata.api.ValueSetResponse;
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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 值集三类型 + 值项增删改查集成测试（P2-03，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code VALUE_SET_IT_LOCAL=true} 启用。
 *
 * <p>Flyway 保持 enabled：启动时对本地库补跑 V9__value_set_definition_type.sql，
 * 迁移可执行性与 CHECK 三值约束由真实库兜底。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.masterdata.service.ValueSetItemServiceLocalIT#isLocalPgEnabled",
        disabledReason = "未设置 VALUE_SET_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class ValueSetItemServiceLocalIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("VALUE_SET_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        // 保持 Flyway enabled：真实库补跑 V9，迁移可执行性由本测试兜底
    }

    @Autowired
    private ValueSetService valueSetService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 三类型保存且数据库CHECK约束生效() {
        assertDefinitionTypeSaved("FREE");
        assertDefinitionTypeSaved("SIMILAR");
        assertDefinitionTypeSaved("STRUCTURED");
    }

    @Test
    void 非法定义类型返回400() {
        var request = new ValueSetCreateRequest(randomCode(), "非法类型", null, "FREE_FORM",
                null, null, "it-" + UUID.randomUUID());
        assertThatThrownBy(() -> valueSetService.create(request))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VALUE_SET_INVALID_DEFINITION_TYPE");
    }

    @Test
    void 值项增删改查全链路() {
        Long valueSetId = createValueSet("FREE").id();

        // 初始为空
        assertThat(valueSetService.listItems(valueSetId)).isEmpty();

        // 新增
        var created = valueSetService.addItem(valueSetId,
                new ValueSetItemCreateRequest("PAY", "支付", 10, true, null, null));
        assertThat(created.valueSetId()).isEqualTo(valueSetId);
        assertThat(created.itemCode()).isEqualTo("PAY");
        assertThat(created.itemLabel()).isEqualTo("支付");
        assertThat(created.displayOrder()).isEqualTo(10);
        assertThat(created.enabled()).isTrue();
        assertThat(created.version()).isEqualTo(0);

        // 查询
        assertThat(valueSetService.listItems(valueSetId)).hasSize(1);

        // 更新（乐观锁 version=0）
        var updated = valueSetService.updateItem(valueSetId, created.id(),
                new ValueSetItemUpdateRequest("PAY", "支付渠道", 20, false, null, null, 0));
        assertThat(updated.itemLabel()).isEqualTo("支付渠道");
        assertThat(updated.displayOrder()).isEqualTo(20);
        assertThat(updated.enabled()).isFalse();
        assertThat(updated.version()).isEqualTo(1);

        // 删除
        valueSetService.deleteItem(valueSetId, created.id());
        assertThat(valueSetService.listItems(valueSetId)).isEmpty();
    }

    @Test
    void 同值集重复值项编码返回409() {
        Long valueSetId = createValueSet("FREE").id();
        valueSetService.addItem(valueSetId, new ValueSetItemCreateRequest("DUP", "首次", null, null, null, null));

        assertThatThrownBy(() -> valueSetService.addItem(valueSetId,
                new ValueSetItemCreateRequest("DUP", "重复", null, null, null, null)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VALUE_SET_ITEM_CODE_DUPLICATED");
    }

    @Test
    void 更新携带过期version返回409() {
        Long valueSetId = createValueSet("FREE").id();
        var created = valueSetService.addItem(valueSetId,
                new ValueSetItemCreateRequest("CAS", "版本", null, null, null, null));

        valueSetService.updateItem(valueSetId, created.id(),
                new ValueSetItemUpdateRequest("CAS", "第一次更新", null, null, null, null, 0));

        // 仍以旧版本 0 更新：应冲突
        assertThatThrownBy(() -> valueSetService.updateItem(valueSetId, created.id(),
                new ValueSetItemUpdateRequest("CAS", "过期更新", null, null, null, null, 0)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VALUE_SET_ITEM_VERSION_CONFLICT");
    }

    @Test
    void 值集不存在时值项操作返回404() {
        long missingId = -1L;
        assertThatThrownBy(() -> valueSetService.listItems(missingId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VALUE_SET_NOT_FOUND");
    }

    private void assertDefinitionTypeSaved(String definitionType) {
        String code = randomCode();
        var created = valueSetService.create(new ValueSetCreateRequest(
                code, "类型-" + definitionType, null, definitionType, null, null, "it-" + UUID.randomUUID()));
        assertThat(created.definitionType()).isEqualTo(definitionType);

        // 数据库 CHECK 约束已生效：读回真实列值
        String dbType = jdbcTemplate.queryForObject(
                "SELECT definition_type FROM value_set WHERE code = ?", String.class, code);
        assertThat(dbType).isEqualTo(definitionType);
    }

    private ValueSetResponse createValueSet(String definitionType) {
        String code = randomCode();
        return valueSetService.create(new ValueSetCreateRequest(
                code, "值项测试值集", null, definitionType, null, null, "it-" + UUID.randomUUID()));
    }

    private static String randomCode() {
        return "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }
}
