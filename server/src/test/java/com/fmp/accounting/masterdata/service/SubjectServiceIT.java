package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.shared.support.TestDb;

import com.fmp.accounting.masterdata.api.SubjectCreateRequest;
import com.fmp.accounting.masterdata.api.SubjectImportResult;
import com.fmp.accounting.masterdata.api.SubjectUpdateRequest;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 科目新增/编辑/初始化导入集成测试（P2-06，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code SUBJECT_MAINT_IT_LOCAL=true} 启用。
 *
 * <p>Flyway 保持 enabled：启动时对本地库补跑 V8__subject.sql，迁移可执行性由真实库兜底。
 * 数据隔离沿用 P2-02 约定：随机编码/名称前缀，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.masterdata.service.SubjectServiceIT#isLocalPgEnabled",
        disabledReason = "未设置 SUBJECT_MAINT_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class SubjectServiceIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("SUBJECT_MAINT_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        // 保持 Flyway enabled：真实库补跑 V8，迁移可执行性由本测试兜底
    }

    @Autowired
    private SubjectService subjectService;

    @Test
    void 同一requestId重放返回首次创建结果() {
        String requestId = "it-" + UUID.randomUUID();
        String prefix = "ID" + random();
        String rootCode = prefix + "R";
        var request = new SubjectCreateRequest(
                null, rootCode, "幂等科目" + prefix, null, 1, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), null, null, requestId);

        var first = subjectService.create(request);
        var replayed = subjectService.create(request);

        assertThat(replayed.id()).isEqualTo(first.id());
        assertThat(replayed.code()).isEqualTo(rootCode);
        assertThat(replayed.rowVersion()).isEqualTo(0L);
    }

    @Test
    void 新增成功且子级编码按父级编码加本级段生成() {
        String prefix = "IT" + random();
        String rootCode = prefix + "R";

        var root = subjectService.create(new SubjectCreateRequest(
                null, rootCode, "资产" + prefix, null, 1, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), null, null, requestId()));
        assertThat(root.id()).isNotNull();
        assertThat(root.code()).isEqualTo(rootCode);
        assertThat(root.level()).isEqualTo(1);
        assertThat(root.status()).isEqualTo("DRAFT");
        assertThat(root.rowVersion()).isEqualTo(0L);

        var child = subjectService.create(new SubjectCreateRequest(
                root.id(), "01", "流动资产" + prefix, null, 2, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), null, null, requestId()));
        assertThat(child.parentId()).isEqualTo(root.id());
        assertThat(child.code()).isEqualTo(rootCode + "01");
        assertThat(child.level()).isEqualTo(2);

        var grand = subjectService.create(new SubjectCreateRequest(
                child.id(), "001", "库存现金" + prefix, null, 3, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), null, null, requestId()));
        assertThat(grand.code()).isEqualTo(rootCode + "01001");
        assertThat(grand.level()).isEqualTo(3);
    }

    @Test
    void 编辑时编码余额方向属性级别与库中不一致逐一被拒绝() {
        String prefix = "IM" + random();
        String rootCode = prefix + "R";
        var created = subjectService.create(new SubjectCreateRequest(
                null, rootCode, "不可改项" + prefix, null, 1, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), null, null, requestId()));

        // 编码
        assertImmutableRejected(created.id(),
                new SubjectUpdateRequest(rootCode + "X", "不可改项" + prefix, null, 1, "ASSET", "DEBIT",
                        "CNY", LocalDate.of(2026, 1, 1), null, null, 0L), "编码");
        // 级别
        assertImmutableRejected(created.id(),
                new SubjectUpdateRequest(rootCode, "不可改项" + prefix, null, 2, "ASSET", "DEBIT",
                        "CNY", LocalDate.of(2026, 1, 1), null, null, 0L), "级别");
        // 属性
        assertImmutableRejected(created.id(),
                new SubjectUpdateRequest(rootCode, "不可改项" + prefix, null, 1, "LIABILITY", "DEBIT",
                        "CNY", LocalDate.of(2026, 1, 1), null, null, 0L), "属性");
        // 余额方向
        assertImmutableRejected(created.id(),
                new SubjectUpdateRequest(rootCode, "不可改项" + prefix, null, 1, "ASSET", "CREDIT",
                        "CNY", LocalDate.of(2026, 1, 1), null, null, 0L), "余额方向");
    }

    @Test
    void 名称加币种重复被拒绝且编辑改为他人重复值也被拒绝() {
        String prefix = "DC" + random();
        String name = "库存现金" + prefix;
        subjectService.create(new SubjectCreateRequest(
                null, prefix + "A", name, null, 1, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), null, null, requestId()));

        // 同名同币种新增 → 409
        assertThatThrownBy(() -> subjectService.create(new SubjectCreateRequest(
                null, prefix + "B", name, null, 1, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), null, null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_SUBJECT_NAME_CURRENCY_DUPLICATED");

        // 同名不同币种 → 允许
        var usd = subjectService.create(new SubjectCreateRequest(
                null, prefix + "C", name, null, 1, "ASSET", "DEBIT", "USD",
                LocalDate.of(2026, 1, 1), null, null, requestId()));

        // 编辑 usd 为 name + CNY（与他人重复）→ 409
        assertThatThrownBy(() -> subjectService.update(usd.id(), new SubjectUpdateRequest(
                prefix + "C", name, null, 1, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), null, null, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_SUBJECT_NAME_CURRENCY_DUPLICATED");
    }

    @Test
    void 编辑成功仅更新可改字段且rowVersion递增() {
        String prefix = "OK" + random();
        String rootCode = prefix + "R";
        var created = subjectService.create(new SubjectCreateRequest(
                null, rootCode, "编辑前" + prefix, null, 1, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), null, "原说明", requestId()));

        var updated = subjectService.update(created.id(), new SubjectUpdateRequest(
                rootCode, "编辑后" + prefix, "Edited", 1, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1), "新说明", 0L));
        assertThat(updated.name()).isEqualTo("编辑后" + prefix);
        assertThat(updated.nameEn()).isEqualTo("Edited");
        assertThat(updated.status()).isEqualTo("DRAFT");
        assertThat(updated.remark()).isEqualTo("新说明");
        assertThat(updated.rowVersion()).isEqualTo(1L);
        // 不可改项保持不变
        assertThat(updated.code()).isEqualTo(rootCode);
        assertThat(updated.level()).isEqualTo(1);
        assertThat(updated.attribute()).isEqualTo("ASSET");
        assertThat(updated.balanceDirection()).isEqualTo("DEBIT");
    }

    @Test
    void 导入成功与失败行明细并存且失败不中断其余行() {
        String prefix = "IMP" + random();
        String rootCode = prefix + "R";
        String name = "导入科目" + prefix;
        // 本用例失败行为仅覆盖行级校验失败（不中断其余行）；
        // 数据库写入失败（如编码重复）在同一事务内会使整批回滚，不在本用例造数验证
        String csv = "parentCode,code,name,nameEn,level,attribute,balanceDirection,currency,status,effectiveFrom,effectiveTo,remark\n"
                + "," + rootCode + "," + name + ",,1,ASSET,DEBIT,CNY,,2026-01-01,,\n"
                + rootCode + ",01," + name + "-人民币,,2,ASSET,DEBIT,CNY,,2026-01-01,,\n"
                + ",BADLVL,错误级别,,2,ASSET,DEBIT,CNY,,2026-01-01,,\n"
                + "," + prefix + "B," + name + ",,1,ASSET,DEBIT,CNY,,2026-01-01,,\n";

        SubjectImportResult result = subjectService.importSubjects(new MockMultipartFile(
                "file", "subjects.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)));

        assertThat(result.total()).isEqualTo(4);
        assertThat(result.successCount()).isEqualTo(2);
        assertThat(result.failedCount()).isEqualTo(2);

        // 第 2、3 行成功：编码按父级编码+本级段生成
        SubjectImportResult.Row row2 = result.rows().get(0);
        assertThat(row2.line()).isEqualTo(2);
        assertThat(row2.success()).isTrue();
        assertThat(row2.code()).isEqualTo(rootCode);
        assertThat(row2.id()).isNotNull();

        SubjectImportResult.Row row3 = result.rows().get(1);
        assertThat(row3.line()).isEqualTo(3);
        assertThat(row3.success()).isTrue();
        assertThat(row3.code()).isEqualTo(rootCode + "01");

        // 第 4 行失败：级别与上级不一致
        SubjectImportResult.Row row4 = result.rows().get(2);
        assertThat(row4.line()).isEqualTo(4);
        assertThat(row4.success()).isFalse();
        assertThat(row4.message()).contains("level 须为 1");

        // 第 5 行失败：名称+币种重复（与第 2 行重复）
        SubjectImportResult.Row row5 = result.rows().get(3);
        assertThat(row5.line()).isEqualTo(5);
        assertThat(row5.success()).isFalse();
        assertThat(row5.message()).contains("名称+币种重复");
    }

    private void assertImmutableRejected(Long id, SubjectUpdateRequest request, String field) {
        assertThatThrownBy(() -> subjectService.update(id, request))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.getCode()).isEqualTo("MD_SUBJECT_IMMUTABLE_FIELD");
                    assertThat(biz.getMessage()).contains(field);
                });
    }

    private static String random() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }
}
