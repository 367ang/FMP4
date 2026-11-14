package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.SubjectStatusRequest;
import com.fmp.accounting.masterdata.api.SubjectUpdateRequest;
import com.fmp.accounting.masterdata.api.ValueSetReferenceResponse;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * 科目冻结/解冻与删除约束集成测试（P2-07，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code SUBJECT_FREEZE_IT_LOCAL=true} 启用。
 *
 * <p>数据隔离：每个用例用随机编码前缀插入科目，多次执行互不影响；
 * 引用约束用例以 {@link MockitoBean} 替换 {@link ReferenceQueryService} 构造引用方。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.masterdata.service.SubjectFreezeLocalIT#isLocalPgEnabled",
        disabledReason = "未设置 SUBJECT_FREEZE_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class SubjectFreezeLocalIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("SUBJECT_FREEZE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
    }

    @Autowired
    private SubjectService subjectService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 引用查询服务替换为 mock：默认返回空（无引用），特定用例构造引用方 */
    @MockitoBean
    private ReferenceQueryService referenceQueryService;

    @Test
    void 冻结成功草稿转冻结且rowVersion递增() {
        long id = insertSubject(null, unique("FZ"), 1);

        var frozen = subjectService.freeze(id, new SubjectStatusRequest(0L));

        assertThat(frozen.status()).isEqualTo("FROZEN");
        assertThat(frozen.rowVersion()).isEqualTo(1L);
        assertThat(statusOf(id)).isEqualTo("FROZEN");
    }

    @Test
    void 重复冻结被拒() {
        long id = insertSubject(null, unique("RF"), 1);
        subjectService.freeze(id, new SubjectStatusRequest(0L));

        assertThatThrownBy(() -> subjectService.freeze(id, new SubjectStatusRequest(1L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_SUBJECT_INVALID_STATUS_TRANSITION");
    }

    @Test
    void 停用科目冻结被拒() {
        long id = insertSubject(null, unique("DF"), 1);
        jdbcTemplate.update("UPDATE subject SET status = 'DISABLED', row_version = row_version + 1 WHERE id = ?", id);

        assertThatThrownBy(() -> subjectService.freeze(id, new SubjectStatusRequest(1L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_SUBJECT_INVALID_STATUS_TRANSITION");
    }

    @Test
    void 解冻成功恢复草稿且rowVersion递增() {
        long id = insertSubject(null, unique("UF"), 1);
        subjectService.freeze(id, new SubjectStatusRequest(0L));

        var unfrozen = subjectService.unfreeze(id, new SubjectStatusRequest(1L));

        assertThat(unfrozen.status()).isEqualTo("DRAFT");
        assertThat(unfrozen.rowVersion()).isEqualTo(2L);
        assertThat(statusOf(id)).isEqualTo("DRAFT");
    }

    @Test
    void 冻结携带过期rowVersion被拒() {
        long id = insertSubject(null, unique("CV"), 1);
        subjectService.freeze(id, new SubjectStatusRequest(0L));

        assertThatThrownBy(() -> subjectService.freeze(id, new SubjectStatusRequest(0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_SUBJECT_VERSION_CONFLICT");
    }

    @Test
    void 有子级科目删除被拒() {
        long rootId = insertSubject(null, unique("PC"), 1);
        insertSubject(rootId, unique("CC"), 2);

        assertThatThrownBy(() -> subjectService.delete(rootId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_SUBJECT_HAS_CHILDREN");
    }

    @Test
    void 无子级科目删除成功() {
        long id = insertSubject(null, unique("DL"), 1);

        subjectService.delete(id);

        assertThat(countOf(id)).isZero();
    }

    @Test
    void 引用方存在时删除被拒() {
        long id = insertSubject(null, unique("RD"), 1);
        when(referenceQueryService.listReferences("SUBJECT", id))
                .thenReturn(List.of(new ValueSetReferenceResponse("data_rule", "DR-" + id, "数据规则", "1")));

        assertThatThrownBy(() -> subjectService.delete(id))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_SUBJECT_REFERENCED");
    }

    @Test
    void 冻结态科目删除被拒() {
        long id = insertSubject(null, unique("FD"), 1);
        subjectService.freeze(id, new SubjectStatusRequest(0L));

        assertThatThrownBy(() -> subjectService.delete(id))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_SUBJECT_FROZEN");
    }

    @Test
    void 冻结后update被拒409() {
        String code = unique("FU");
        long id = insertSubject(null, code, 1);
        subjectService.freeze(id, new SubjectStatusRequest(0L));

        assertThatThrownBy(() -> subjectService.update(id, new SubjectUpdateRequest(
                code, "冻结后改名", null, 1, "ASSET", "DEBIT", "CNY",
                LocalDate.of(2026, 1, 1), null, null, 1L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_SUBJECT_FROZEN");
    }

    @Test
    void 草稿科目直接解冻被拒() {
        long id = insertSubject(null, unique("DU"), 1);

        assertThatThrownBy(() -> subjectService.unfreeze(id, new SubjectStatusRequest(0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("MD_SUBJECT_INVALID_STATUS_TRANSITION");
    }

    private long insertSubject(Long parentId, String code, int level) {
        Long id = jdbcTemplate.queryForObject(
                "INSERT INTO subject (parent_id, code, name, level, attribute, balance_direction, currency, status, effective_from) "
                        + "VALUES (?, ?, ?, ?, 'ASSET', 'DEBIT', 'CNY', 'DRAFT', CURRENT_DATE) RETURNING id",
                Long.class, parentId, code, "科目" + code, level);
        assertThat(id).isNotNull();
        return id;
    }

    private String statusOf(long id) {
        return jdbcTemplate.queryForObject("SELECT status FROM subject WHERE id = ?", String.class, id);
    }

    private long countOf(long id) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM subject WHERE id = ?", Long.class, id);
    }

    private static String unique(String label) {
        return label + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }
}
