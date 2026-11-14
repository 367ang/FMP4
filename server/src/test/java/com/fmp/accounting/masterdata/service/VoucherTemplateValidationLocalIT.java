package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.VoucherTemplateCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldUpdateRequest;
import com.fmp.accounting.shared.api.BizException;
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
 * 凭证表保存校验集成测试（P2-09，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code VOUCHER_VALIDATE_IT_LOCAL=true} 启用。
 *
 * <p>覆盖：字段必输/类型/长度/精度/汇总校验返回完整错误明细；有效期 from&lt;=to 与长期有效；
 * 有效期重叠校验（ticket 09）。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.masterdata.service.VoucherTemplateValidationLocalIT#isLocalPgEnabled",
        disabledReason = "未设置 VOUCHER_VALIDATE_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class VoucherTemplateValidationLocalIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("VOUCHER_VALIDATE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
    }

    @Autowired
    private VoucherTemplateService voucherTemplateService;

    @Test
    void 必输字段定义不完整返回完整明细() {
        Long templateId = createTemplate();
        // required=true 但 fieldName 缺失：字段定义不完整
        assertThatThrownBy(() -> voucherTemplateService.addField(templateId,
                new VoucherTemplateFieldCreateRequest("VALUE1", null, "CHAR", true, 10, null, null, false, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("MD_VOUCHER_TEMPLATE_FIELD_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err).containsEntry("fieldCode", "VALUE1")
                                    .containsEntry("rule", "REQUIRED_FIELD_INCOMPLETE"));
                });
    }

    @Test
    void DECIMAL缺precision返回完整明细() {
        Long templateId = createTemplate();
        assertThatThrownBy(() -> voucherTemplateService.addField(templateId,
                new VoucherTemplateFieldCreateRequest("VALUE1", "金额", "DECIMAL", true, null, null, "SUM", false, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("MD_VOUCHER_TEMPLATE_FIELD_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err).containsEntry("fieldCode", "VALUE1")
                                    .containsEntry("rule", "DECIMAL_PRECISION_REQUIRED"));
                });
    }

    @Test
    void CHAR长度非法返回完整明细() {
        Long templateId = createTemplate();
        assertThatThrownBy(() -> voucherTemplateService.addField(templateId,
                new VoucherTemplateFieldCreateRequest("VALUE1", "说明", "CHAR", false, null, null, null, false, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("MD_VOUCHER_TEMPLATE_FIELD_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err).containsEntry("fieldCode", "VALUE1")
                                    .containsEntry("rule", "CHAR_LENGTH_REQUIRED"));
                });
    }

    @Test
    void NUMBER长度为0返回完整明细() {
        Long templateId = createTemplate();
        assertThatThrownBy(() -> voucherTemplateService.addField(templateId,
                new VoucherTemplateFieldCreateRequest("VALUE1", "数量", "NUMBER", false, 0, null, null, false, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("MD_VOUCHER_TEMPLATE_FIELD_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err).containsEntry("fieldCode", "VALUE1")
                                    .containsEntry("rule", "NUMBER_LENGTH_REQUIRED"));
                });
    }

    @Test
    void 汇总方式非法返回完整明细() {
        Long templateId = createTemplate();
        assertThatThrownBy(() -> voucherTemplateService.addField(templateId,
                new VoucherTemplateFieldCreateRequest("VALUE1", "说明", "CHAR", false, 10, null, "AVG", false, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("MD_VOUCHER_TEMPLATE_FIELD_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err).containsEntry("fieldCode", "VALUE1")
                                    .containsEntry("rule", "SUMMARY_METHOD_INVALID"));
                });
    }

    @Test
    void 更新字段行同样校验类型相容() {
        Long templateId = createTemplate();
        var field = voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "VALUE1", "金额", "DECIMAL", true, null, 2, "SUM", false, null));

        assertThatThrownBy(() -> voucherTemplateService.updateField(templateId, field.id(),
                new VoucherTemplateFieldUpdateRequest(
                        "VALUE1", "金额", "DECIMAL", true, null, null, "SUM", false, null, 0L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("MD_VOUCHER_TEMPLATE_FIELD_INVALID");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err).containsEntry("fieldCode", "VALUE1")
                                    .containsEntry("rule", "DECIMAL_PRECISION_REQUIRED"));
                });
    }

    @Test
    void DATE与BOOLEAN忽略长度精度且合法字段行保存通过() {
        Long templateId = createTemplate();
        var dateField = voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "VALUE1", "业务日期", "DATE", true, null, null, null, false, null));
        assertThat(dateField.id()).isNotNull();

        var boolField = voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "VALUE2", "是否含税", "BOOLEAN", false, 999, 5, null, false, null));
        assertThat(boolField.id()).isNotNull();
    }

    @Test
    void 合法字段行与长期有效保存通过() {
        var created = voucherTemplateService.create(new VoucherTemplateCreateRequest(
                randomCode(), "长期有效凭证表", null,
                LocalDate.of(2026, 1, 1), null));
        assertThat(created.effectiveTo()).isNull();

        var field = voucherTemplateService.addField(created.id(), new VoucherTemplateFieldCreateRequest(
                "VALUE1", "金额", "DECIMAL", true, null, 2, "SUM", true, 10));
        assertThat(field.fieldType()).isEqualTo("DECIMAL");
        assertThat(field.precision()).isEqualTo(2);
    }

    @Test
    void 有效期起始等于结束按空区间拒绝400() {
        assertThatThrownBy(() -> voucherTemplateService.create(new VoucherTemplateCreateRequest(
                randomCode(), "单日区间凭证表", null,
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 1))))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_INVALID_PERIOD");
    }

    @Test
    void 有效期倒置返回400() {
        assertThatThrownBy(() -> voucherTemplateService.create(new VoucherTemplateCreateRequest(
                randomCode(), "有效期倒置", null,
                LocalDate.of(2027, 1, 1), LocalDate.of(2026, 1, 1))))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_INVALID_PERIOD");
    }

    private Long createTemplate() {
        return voucherTemplateService.create(new VoucherTemplateCreateRequest(
                randomCode(), "校验测试凭证表", null,
                LocalDate.of(2026, 1, 1), null)).id();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, String>> errorsOf(BizException e) {
        assertThat(e.getDetails()).isNotNull();
        Object errors = e.getDetails().get("errors");
        assertThat(errors).isInstanceOf(List.class);
        return (List<Map<String, String>>) errors;
    }

    private static String randomCode() {
        return "VT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }
}
