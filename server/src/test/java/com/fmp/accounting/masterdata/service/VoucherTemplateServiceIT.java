package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.shared.support.TestDb;

import com.fmp.accounting.masterdata.api.VoucherTemplateCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldUpdateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateResponse;
import com.fmp.accounting.masterdata.api.VoucherTemplateStatusRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateUpdateRequest;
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
 * 凭证表头行结构集成测试（P2-04，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code VOUCHER_TEMPLATE_IT_LOCAL=true} 启用。
 *
 * <p>Flyway 保持 enabled：启动时对本地库补跑 V10__voucher_template.sql，
 * 迁移可执行性与 (template_id, field_code) 唯一约束由真实库兜底。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.masterdata.service.VoucherTemplateServiceIT#isLocalPgEnabled",
        disabledReason = "未设置 VOUCHER_TEMPLATE_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class VoucherTemplateServiceIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("VOUCHER_TEMPLATE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        // 保持 Flyway enabled：真实库补跑 V10，迁移可执行性由本测试兜底
    }

    @Autowired
    private VoucherTemplateService voucherTemplateService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 同一requestId重放返回首次创建结果() {
        String requestId = "it-" + UUID.randomUUID();
        String code = randomCode();
        var request = new VoucherTemplateCreateRequest(
                code, "幂等凭证表", null, LocalDate.of(2026, 1, 1), null, requestId);

        var first = voucherTemplateService.create(request);
        var replayed = voucherTemplateService.create(request);

        assertThat(replayed.id()).isEqualTo(first.id());
        assertThat(replayed.code()).isEqualTo(code);
        assertThat(replayed.rowVersion()).isEqualTo(0L);
    }

    @Test
    void 头CRUD全链路() {
        String code = randomCode();
        // 创建（status 缺省 DRAFT）
        var created = voucherTemplateService.create(new VoucherTemplateCreateRequest(
                code, "付款凭证", "付款业务记账凭证",
                LocalDate.of(2026, 1, 1), null, requestId()));
        assertThat(created.id()).isNotNull();
        assertThat(created.status()).isEqualTo("DRAFT");
        assertThat(created.rowVersion()).isEqualTo(0L);

        // 查询详情
        var fetched = voucherTemplateService.get(created.id());
        assertThat(fetched.code()).isEqualTo(code);
        assertThat(fetched.name()).isEqualTo("付款凭证");

        // 更新（乐观锁 rowVersion=0）：状态不可经 update 变更，仍为 DRAFT
        var updated = voucherTemplateService.update(created.id(), new VoucherTemplateUpdateRequest(
                code, "付款凭证（改）", "更新后的描述",
                LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1), 0L));
        assertThat(updated.name()).isEqualTo("付款凭证（改）");
        assertThat(updated.status()).isEqualTo("DRAFT");
        assertThat(updated.rowVersion()).isEqualTo(1L);

        // 删除
        voucherTemplateService.delete(created.id());
        assertThatThrownBy(() -> voucherTemplateService.get(created.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_NOT_FOUND");
    }

    @Test
    void 字段行CRUD全链路() {
        Long templateId = createTemplate();

        // 初始为空
        assertThat(voucherTemplateService.listFields(templateId)).isEmpty();

        // 新增
        var created = voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "VALUE1", "金额", "DECIMAL", true, null, 2, "SUM", true, 10));
        assertThat(created.templateId()).isEqualTo(templateId);
        assertThat(created.fieldCode()).isEqualTo("VALUE1");
        assertThat(created.fieldName()).isEqualTo("金额");
        assertThat(created.fieldType()).isEqualTo("DECIMAL");
        assertThat(created.required()).isTrue();
        assertThat(created.precision()).isEqualTo(2);
        assertThat(created.summaryMethod()).isEqualTo("SUM");
        assertThat(created.reversalFlag()).isTrue();
        assertThat(created.displayOrder()).isEqualTo(10);
        assertThat(created.rowVersion()).isEqualTo(0L);

        // 查询
        assertThat(voucherTemplateService.listFields(templateId)).hasSize(1);

        // 更新（乐观锁 rowVersion=0）
        var updated = voucherTemplateService.updateField(templateId, created.id(),
                new VoucherTemplateFieldUpdateRequest(
                        "VALUE1", "金额（本位币）", "DECIMAL", true, null, 2, "SUM", false, 20, 0L));
        assertThat(updated.fieldName()).isEqualTo("金额（本位币）");
        assertThat(updated.reversalFlag()).isFalse();
        assertThat(updated.displayOrder()).isEqualTo(20);
        assertThat(updated.rowVersion()).isEqualTo(1L);

        // 删除
        voucherTemplateService.deleteField(templateId, created.id());
        assertThat(voucherTemplateService.listFields(templateId)).isEmpty();
    }

    @Test
    void 同凭证表重复字段编码返回409且数据库唯一索引兜底() {
        Long templateId = createTemplate();
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "DUP", "首次", "CHAR", false, 150, null, null, false, null));

        assertThatThrownBy(() -> voucherTemplateService.addField(templateId,
                new VoucherTemplateFieldCreateRequest("DUP", "重复", "CHAR", false, 150, null, null, false, null)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_FIELD_CODE_DUPLICATED");

        // 数据库唯一索引已生效：直接以 SQL 读回列值，并确认唯一索引存在
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM voucher_template_field WHERE template_id = ? AND field_code = 'DUP'",
                Integer.class, templateId);
        assertThat(count).isEqualTo(1);
        Integer indexCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes WHERE tablename = 'voucher_template_field' "
                        + "AND indexname = 'uk_voucher_template_field_code'",
                Integer.class);
        assertThat(indexCount).isEqualTo(1);
    }

    @Test
    void 头乐观锁过期rowVersion返回409() {
        Long templateId = createTemplate();
        voucherTemplateService.update(templateId, new VoucherTemplateUpdateRequest(
                "TMP_" + randomSuffix(), "第一次更新", null,
                LocalDate.of(2026, 1, 1), null, 0L));

        assertThatThrownBy(() -> voucherTemplateService.update(templateId, new VoucherTemplateUpdateRequest(
                "TMP_" + randomSuffix(), "过期更新", null,
                LocalDate.of(2026, 1, 1), null, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_VERSION_CONFLICT");
    }

    @Test
    void 冻结端点CAS全链路_重复冻结与版本冲突409() {
        var created = voucherTemplateService.create(new VoucherTemplateCreateRequest(
                randomCode(), "冻结端点凭证表", "P2-04 补交付",
                LocalDate.of(2026, 1, 1), null, requestId()));
        assertThat(created.status()).isEqualTo("DRAFT");

        // 冻结成功：DRAFT → FROZEN（CAS，row_version + 1）
        var frozen = voucherTemplateService.freeze(created.id(),
                new VoucherTemplateStatusRequest(created.rowVersion()));
        assertThat(frozen.status()).isEqualTo("FROZEN");
        assertThat(frozen.rowVersion()).isEqualTo(created.rowVersion() + 1);

        // 重复冻结：前置状态不匹配 → 409
        assertThatThrownBy(() -> voucherTemplateService.freeze(created.id(),
                new VoucherTemplateStatusRequest(frozen.rowVersion())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_INVALID_STATUS_TRANSITION");

        // 版本冲突：携带旧版本 → 409
        assertThatThrownBy(() -> voucherTemplateService.freeze(created.id(),
                new VoucherTemplateStatusRequest(created.rowVersion())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_VERSION_CONFLICT");
    }

    @Test
    void 冻结后update被拒409() {
        Long templateId = createTemplate();
        // 凭证表无冻结专用端点（status 仅冻结/解冻端点变更），此处直置 FROZEN 模拟冻结态
        jdbcTemplate.update(
                "UPDATE voucher_template SET status = 'FROZEN', row_version = row_version + 1 WHERE id = ?",
                templateId);

        assertThatThrownBy(() -> voucherTemplateService.update(templateId, new VoucherTemplateUpdateRequest(
                "TMP_" + randomSuffix(), "冻结后改名", null,
                LocalDate.of(2026, 1, 1), null, 1L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_FROZEN");
    }

    @Test
    void 冻结后子资源字段行增删改被拒409() {
        Long templateId = createTemplate();
        var field = voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "VALUE1", "金额", "DECIMAL", true, null, 2, "SUM", true, 10));
        // 凭证表无冻结专用端点（status 仅冻结/解冻端点变更），此处直置 FROZEN 模拟冻结态
        jdbcTemplate.update(
                "UPDATE voucher_template SET status = 'FROZEN', row_version = row_version + 1 WHERE id = ?",
                templateId);

        // 子资源操作前校验父对象 DRAFT：FROZEN 后新增/更新/删除字段行一律 409
        assertThatThrownBy(() -> voucherTemplateService.addField(templateId,
                new VoucherTemplateFieldCreateRequest("VALUE2", "数量", "NUMBER", false, 18, null, "SUM", false, 20)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_FROZEN");
        assertThatThrownBy(() -> voucherTemplateService.updateField(templateId, field.id(),
                new VoucherTemplateFieldUpdateRequest(
                        "VALUE1", "金额（本位币）", "DECIMAL", true, null, 2, "SUM", false, 20, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_FROZEN");
        assertThatThrownBy(() -> voucherTemplateService.deleteField(templateId, field.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_FROZEN");
    }

    @Test
    void 字段行乐观锁过期rowVersion返回409() {
        Long templateId = createTemplate();
        var field = voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "CAS", "版本", "CHAR", false, 64, null, null, false, null));
        voucherTemplateService.updateField(templateId, field.id(), new VoucherTemplateFieldUpdateRequest(
                "CAS", "第一次更新", "CHAR", false, 64, null, null, false, null, 0L));

        assertThatThrownBy(() -> voucherTemplateService.updateField(templateId, field.id(),
                new VoucherTemplateFieldUpdateRequest("CAS", "过期更新", "CHAR", false, 64, null, null, false, null, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_FIELD_VERSION_CONFLICT");
    }

    @Test
    void 有效期倒置返回400() {
        assertThatThrownBy(() -> voucherTemplateService.create(new VoucherTemplateCreateRequest(
                randomCode(), "有效期倒置", null,
                LocalDate.of(2027, 1, 1), LocalDate.of(2026, 1, 1), requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_INVALID_PERIOD");
    }

    @Test
    void 有效期起始等于结束按空区间拒绝400() {
        assertThatThrownBy(() -> voucherTemplateService.create(new VoucherTemplateCreateRequest(
                randomCode(), "空区间凭证表", null,
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 1), requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_INVALID_PERIOD");
    }

    @Test
    void 字段行缺省值保存() {
        Long templateId = createTemplate();
        // DATE 忽略长度/精度（P2-09 保存校验），可全空值验证缺省值
        var created = voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "VALUE1", "说明", "DATE", null, null, null, null, null, null));

        assertThat(created.required()).isFalse();
        assertThat(created.reversalFlag()).isFalse();
        assertThat(created.displayOrder()).isEqualTo(0);
        assertThat(created.summaryMethod()).isNull();
    }

    @Test
    void 凭证表编码重复返回409() {
        String code = randomCode();
        voucherTemplateService.create(new VoucherTemplateCreateRequest(
                code, "首次", null, LocalDate.of(2026, 1, 1), null, requestId()));

        assertThatThrownBy(() -> voucherTemplateService.create(new VoucherTemplateCreateRequest(
                code, "重复编码", null, LocalDate.of(2026, 1, 1), null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_CODE_DUPLICATED");
    }

    @Test
    void 凭证表不存在时字段行操作返回404() {
        assertThatThrownBy(() -> voucherTemplateService.listFields(-1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_VOUCHER_TEMPLATE_NOT_FOUND");
    }

    private Long createTemplate() {
        return voucherTemplateService.create(new VoucherTemplateCreateRequest(
                randomCode(), "字段行测试凭证表", null,
                LocalDate.of(2026, 1, 1), null, requestId())).id();
    }

    private static String randomCode() {
        return "IT_" + randomSuffix();
    }

    private static String randomSuffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }
}
