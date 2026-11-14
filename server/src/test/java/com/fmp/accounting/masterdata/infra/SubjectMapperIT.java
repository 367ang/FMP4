package com.fmp.accounting.masterdata.infra;

import com.fmp.accounting.masterdata.api.SubjectTreeNode;
import com.fmp.accounting.masterdata.domain.Subject;
import com.fmp.accounting.masterdata.service.SubjectService;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * subject Mapper/查询集成测试（P2-02：证明 V8 表可访问 + 分页查询与树组装正确）。
 *
 * <p>运行模式：本机无 docker，直连本地真实 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code SUBJECT_IT_LOCAL=true} 启用。
 *
 * <p>Flyway 保持 enabled：启动时对本地库补跑 V8__subject.sql（迁移可执行性由真实库兜底）。
 *
 * <p>数据隔离：每个用例用随机编码前缀插入少量科目，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.masterdata.infra.SubjectMapperIT#isLocalPgEnabled",
        disabledReason = "未设置 SUBJECT_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class SubjectMapperIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("SUBJECT_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        // 保持 Flyway enabled：真实库补跑 V8，迁移可执行性由本测试兜底
    }

    @Autowired
    private SubjectMapper mapper;

    @Autowired
    private SubjectService subjectService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 分页查询按编码与名称模糊过滤且总数一致() {
        String prefix = "PG" + random();
        long first = insertSubject(null, prefix + "A1", "库存现金" + prefix, 1);
        long second = insertSubject(first, prefix + "A2", "银行存款" + prefix, 2);

        var pageRequest = new PageRequest();
        pageRequest.setPage(1);
        pageRequest.setPageSize(10);

        var byCode = subjectService.page(prefix, null, pageRequest);
        assertThat(byCode.total()).isGreaterThanOrEqualTo(2);
        assertThat(byCode.list()).anyMatch(s -> s.id().equals(first));
        assertThat(byCode.list()).anyMatch(s -> s.id().equals(second));

        var byName = subjectService.page(null, prefix, pageRequest);
        assertThat(byName.total()).isGreaterThanOrEqualTo(2);
        assertThat(byName.list()).anyMatch(s -> s.id().equals(first));
    }

    @Test
    void 树查询返回级别与父子结构() {
        String prefix = "TR" + random();
        long rootId = insertSubject(null, prefix + "1", "资产" + prefix, 1);
        long childId = insertSubject(rootId, prefix + "2", "流动资产" + prefix, 2);
        long grandId = insertSubject(childId, prefix + "3", "库存现金" + prefix, 3);

        SubjectTreeNode root = findNode(subjectService.tree(), rootId);
        assertThat(root).isNotNull();
        assertThat(root.level()).isEqualTo(1);
        assertThat(root.children()).hasSize(1);

        SubjectTreeNode child = root.children().get(0);
        assertThat(child.id()).isEqualTo(childId);
        assertThat(child.level()).isEqualTo(2);
        assertThat(child.children()).hasSize(1);
        assertThat(child.children().get(0).id()).isEqualTo(grandId);
        assertThat(child.children().get(0).level()).isEqualTo(3);
    }

    @Test
    void selectById读回完整字段() {
        String prefix = "SB" + random();
        long id = insertSubject(null, prefix + "1", "科目" + prefix, 1);

        Subject subject = mapper.selectById(id).orElseThrow();
        assertThat(subject.id()).isEqualTo(id);
        assertThat(subject.parentId()).isNull();
        assertThat(subject.code()).isEqualTo(prefix + "1");
        assertThat(subject.attribute()).isEqualTo("ASSET");
        assertThat(subject.balanceDirection()).isEqualTo("DEBIT");
        assertThat(subject.currency()).isEqualTo("CNY");
        assertThat(subject.status()).isEqualTo("DRAFT");
        assertThat(subject.level()).isEqualTo(1);
        assertThat(subject.rowVersion()).isEqualTo(0L);
        assertThat(subject.effectiveFrom()).isNotNull();
        assertThat(subject.effectiveTo()).isNull();
    }

    private long insertSubject(Long parentId, String code, String name, int level) {
        Long id = jdbcTemplate.queryForObject(
                "INSERT INTO subject (parent_id, code, name, level, attribute, balance_direction, currency, status, effective_from) "
                        + "VALUES (?, ?, ?, ?, 'ASSET', 'DEBIT', 'CNY', 'DRAFT', CURRENT_DATE) RETURNING id",
                Long.class, parentId, code, name, level);
        assertThat(id).isNotNull();
        return id;
    }

    private static SubjectTreeNode findNode(List<SubjectTreeNode> nodes, long id) {
        for (SubjectTreeNode node : nodes) {
            if (node.id() != null && node.id() == id) {
                return node;
            }
            SubjectTreeNode found = findNode(node.children(), id);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static String random() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }
}
