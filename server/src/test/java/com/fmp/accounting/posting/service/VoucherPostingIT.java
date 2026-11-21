package com.fmp.accounting.posting.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EffectiveStatus;
import com.fmp.accounting.posting.domain.EntryKind;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.ReversalStatus;
import com.fmp.accounting.posting.domain.ReviewStatus;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherFamily;
import com.fmp.accounting.posting.domain.VoucherTemplateSnapshot;
import com.fmp.accounting.posting.infra.VoucherSequenceMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * 凭证落库集成测试（P4-07；真实 PostgreSQL，TestDb 直连本地 fmp_dev）。
 *
 * <p>S1 级账务验收用例（任务包 07 DoD）：并发编号不重号、借贷平衡数据库约束触发、
 * 红冲行负数放行与普通行正数约束（应用 + 数据库双层）、号码不复用；
 * 另覆盖单记录防重、红冲防重、三态派生与 attrs 快照一致性校验。
 *
 * <p>数据隔离：posting 三表（entry_line / voucher / voucher_sequence）为本任务属主、测试库中可整体清理；
 * subject / target_record / rule_release 沿用 P2 约定以随机前缀隔离、残留无害。
 */
@SpringBootTest
class VoucherPostingIT {

    /** 编号族与月份组合专用测试月（远离业务期间，与真实凭证互不干扰） */
    private static final String TEST_MONTH = "209901";
    private static final LocalDate TEST_DATE = LocalDate.of(2099, 1, 15);
    private static final String OPERATOR = "it-core";

    private static final ObjectMapper JSON = new ObjectMapper();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        // 并发编号用例需 >2 连接，不用 TestDb.apply（其连接池压至 2），数据源指向不变
        r.add("spring.datasource.url", TestDb::url);
        r.add("spring.datasource.username", TestDb::username);
        r.add("spring.datasource.password", TestDb::password);
        r.add("spring.datasource.hikari.maximum-pool-size", () -> "16");
        r.add("spring.datasource.hikari.minimum-idle", () -> "2");
        r.add("fmp.job.worker.enabled", () -> "false");
        r.add("fmp.job.scheduler.enabled", () -> "false");
    }

    @Autowired
    private VoucherPostingService postingService;
    @Autowired
    private VoucherSequenceMapper sequenceMapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM entry_line");
        jdbc.update("DELETE FROM voucher");
        jdbc.update("DELETE FROM voucher_sequence");
    }

    // ------------------------------------------------------------- 编号（§6.7）

    @Test
    void 并发落库编号不重号且序号连续() throws Exception {
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<String> voucherNos = new CopyOnWriteArrayList<>();
        List<Throwable> failures = new CopyOnWriteArrayList<>();

        // 前置数据在主线程串行构建（rule_release 的 MAX+1 非并发安全），线程内只执行落库竞争编号
        List<VoucherDraft> drafts = new ArrayList<>(threads);
        for (int i = 0; i < threads; i++) {
            drafts.add(systemDraft(TEST_DATE));
        }

        for (int i = 0; i < threads; i++) {
            VoucherDraft draft = drafts.get(i);
            pool.submit(() -> {
                try {
                    start.await();
                    voucherNos.add(postingService.post(draft).voucherNo());
                } catch (Throwable t) {
                    failures.add(t);
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        assertThat(failures).isEmpty();

        // 16 张凭证号互不相同，序号解析后连续（同族同月内 max-min+1 = N）
        assertThat(voucherNos).doesNotHaveDuplicates();
        TreeSet<Long> sequences = new TreeSet<>();
        for (String no : voucherNos) {
            assertThat(no).startsWith("SYS-" + TEST_MONTH + "-");
            sequences.add(Long.parseLong(no.substring(no.lastIndexOf('-') + 1)));
        }
        assertThat(sequences.last() - sequences.first() + 1).isEqualTo(threads);
        // 序列表 current_value 与最大已分配序号一致
        Long current = jdbc.queryForObject(
                "SELECT current_value FROM voucher_sequence WHERE sequence_type = 'SYS' AND accounting_month = ?",
                Long.class, TEST_MONTH);
        assertThat(current).isEqualTo(sequences.last());
    }

    @Test
    void 编号族与月份取会计日期所在月() {
        var result = postingService.post(systemDraft(TEST_DATE));
        assertThat(result.voucherNo()).startsWith("SYS-" + TEST_MONTH + "-");
        var head = postingService.queryVoucher(result.voucherId()).orElseThrow();
        assertThat(head.accountingMonth()).isEqualTo(TEST_MONTH);

        var manual = postingService.post(manualDraft(LocalDate.of(2099, 2, 3)));
        assertThat(manual.voucherNo()).startsWith("MAN-209902-");
    }

    @Test
    void 已回滚凭证号码不复用() {
        long first = postingService.post(systemDraft(TEST_DATE)).voucherId();
        // 财务回滚为逻辑失效（task-09 完整实现），此处直接置 ROLLED_BACK 模拟回滚后状态
        jdbc.update("UPDATE voucher SET effective_status = 'ROLLED_BACK' WHERE id = ?", first);

        String reissued = postingService.post(systemDraft(TEST_DATE)).voucherNo();
        String rolledBack = jdbc.queryForObject("SELECT voucher_no FROM voucher WHERE id = ?", String.class, first);
        assertThat(reissued).isNotEqualTo(rolledBack);
        assertThat(parseSequence(reissued)).isEqualTo(parseSequence(rolledBack) + 1);
    }

    // ------------------------------------------------------------- 借贷平衡（§7.6-3）

    @Test
    void 借贷不平衡_应用层拒绝() {
        var draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL,
                TEST_DATE, "不平衡凭证", null, null, null, null, null, null, OPERATOR,
                List.of(line(subjectId(), Direction.DEBIT, "100.00", targetRecordId(), ruleReleaseId()),
                        line(subjectId(), Direction.CREDIT, "90.00", targetRecordId(), ruleReleaseId())));
        assertThatThrownBy(() -> postingService.post(draft))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_VOUCHER_UNBALANCED"));
        // 拒绝后不残留任何凭证
        assertThat(jdbc.queryForObject("SELECT count(*) FROM voucher", Integer.class)).isZero();
    }

    @Test
    void 借贷不平衡_数据库约束兜底() {
        long subjectId = subjectId();
        insertVoucherHead("SYS-" + TEST_MONTH + "-900001", EntryKind.NORMAL, SourceType.SYSTEM);
        long voucherId = jdbc.queryForObject(
                "SELECT id FROM voucher WHERE voucher_no = 'SYS-" + TEST_MONTH + "-900001'", Long.class);
        // 绕过应用直插不平分录：借 100 / 贷 90；延迟约束触发器在事务提交时校验并拒绝整个提交
        var rejected = catchThrowableOfType(
                () -> transactionTemplate.executeWithoutResult(status -> {
                    insertEntryLine(voucherId, 1, subjectId, Direction.DEBIT, new BigDecimal("100.00"));
                    insertEntryLine(voucherId, 2, subjectId, Direction.CREDIT, new BigDecimal("90.00"));
                }),
                TransactionSystemException.class);
        assertThat(rejected).isNotNull();
        // 提交期触发器异常：TransactionSystemException 的直接 cause 为 PSQLException（无中间翻译层）
        assertThat(rejected.getCause()).isInstanceOf(PSQLException.class);
        assertThat(rejected.getCause().getMessage()).contains("凭证借贷不平衡");
        // 拒绝后整事务回滚，分录未残留
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM entry_line WHERE voucher_id = ?", Integer.class, voucherId);
        assertThat(count).isZero();
    }

    // ------------------------------------------------------------- 金额符号（红线 1）

    @Test
    void 普通凭证负数_应用层拒绝_数据库触发器兜底() {
        long subjectId = subjectId();
        var draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL,
                TEST_DATE, "负数普通凭证", null, null, null, null, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "-100.00"),
                        line(subjectId, Direction.CREDIT, "-100.00")));
        assertThatThrownBy(() -> postingService.post(draft))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_ENTRY_AMOUNT_POSITIVE"));

        // 应用层放行路径之外，直插普通凭证负分录（借贷平衡成立）由行级触发器拒绝
        insertVoucherHead("SYS-" + TEST_MONTH + "-900002", EntryKind.NORMAL, SourceType.SYSTEM);
        long voucherId = jdbc.queryForObject(
                "SELECT id FROM voucher WHERE voucher_no = 'SYS-" + TEST_MONTH + "-900002'", Long.class);
        assertThatThrownBy(() -> insertEntryLine(voucherId, 1, subjectId, Direction.DEBIT, new BigDecimal("-100.00")))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("普通凭证分录金额必须为正");
    }

    @Test
    void 红冲行负数放行_借贷负向平衡成立() {
        long original = postingService.post(systemDraft(TEST_DATE)).voucherId();
        var draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.REVERSAL,
                TEST_DATE, "红冲负数凭证", original, null, null, null, null, null, OPERATOR,
                List.of(line(subjectId(), Direction.DEBIT, "-100.00", targetRecordId(), ruleReleaseId()),
                        line(subjectId(), Direction.CREDIT, "-100.00", targetRecordId(), ruleReleaseId())));
        var result = postingService.post(draft);

        var head = postingService.queryVoucher(result.voucherId()).orElseThrow();
        assertThat(head.entryKind()).isEqualTo(EntryKind.REVERSAL);
        assertThat(head.reversalOfVoucherId()).isEqualTo(original);
        var lines = postingService.queryLines(result.voucherId());
        assertThat(lines).hasSize(2)
                .allSatisfy(l -> assertThat(l.amount()).isLessThan(BigDecimal.ZERO));
    }

    // ------------------------------------------------------------- 防重（§7.6-1 / §7.6-2）

    @Test
    void 单记录防重_同目标记录同事件第二张有效正向拒绝() {
        long targetRecordId = targetRecordId();
        long eventId = 990001L;
        postingService.post(systemDraft(TEST_DATE, VoucherFamily.SYS, targetRecordId, eventId));

        assertThatThrownBy(() -> postingService.post(systemDraft(TEST_DATE, VoucherFamily.SYS, targetRecordId, eventId)))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void 红冲防重_同原凭证第二张有效红冲拒绝_先到先得() {
        long original = postingService.post(systemDraft(TEST_DATE)).voucherId();
        postingService.post(reversalDraft(original));

        assertThatThrownBy(() -> postingService.post(reversalDraft(original)))
                .isInstanceOf(DuplicateKeyException.class);
    }

    // ------------------------------------------------------------- 三态派生（红线 2）

    @Test
    void 三态派生_系统即有效_手工待复核() {
        var system = postingService.queryVoucher(postingService.post(systemDraft(TEST_DATE)).voucherId()).orElseThrow();
        assertThat(system.reviewStatus()).isEqualTo(ReviewStatus.NOT_REQUIRED);
        assertThat(system.effectiveStatus()).isEqualTo(EffectiveStatus.EFFECTIVE);
        assertThat(system.reversalStatus()).isEqualTo(ReversalStatus.NONE);

        var manual = postingService.queryVoucher(
                postingService.post(manualDraft(TEST_DATE)).voucherId()).orElseThrow();
        assertThat(manual.reviewStatus()).isEqualTo(ReviewStatus.PENDING);
        assertThat(manual.effectiveStatus()).isEqualTo(EffectiveStatus.INACTIVE);
        assertThat(manual.voucherNo()).startsWith("MAN-");
    }

    @Test
    void 系统分录来源缺失_应用层拒绝_数据库触发器兜底() {
        long subjectId = subjectId();
        long ruleReleaseId = ruleReleaseId();
        var draft = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL,
                TEST_DATE, "缺规则快照", null, null, null, null, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "100.00", targetRecordId(), null),
                        line(subjectId, Direction.CREDIT, "100.00", targetRecordId(), ruleReleaseId)));
        assertThatThrownBy(() -> postingService.post(draft))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_ENTRY_SOURCE_REQUIRED"));

        insertVoucherHead("SYS-" + TEST_MONTH + "-900003", EntryKind.NORMAL, SourceType.SYSTEM);
        long voucherId = jdbc.queryForObject(
                "SELECT id FROM voucher WHERE voucher_no = 'SYS-" + TEST_MONTH + "-900003'", Long.class);
        // 应用层放行之外，直插缺来源分录（借贷平衡成立）由行级触发器拒绝
        assertThatThrownBy(() -> insertEntryLineWithoutSource(voucherId, subjectId, Direction.DEBIT, new BigDecimal("100.00")))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("系统分录必须关联目标记录与规则快照");
    }

    // ------------------------------------------------------------- attrs 快照一致性

    @Test
    void attrs快照校验_未知键与必输缺失拒绝_合法值JSONB往返() throws Exception {
        var snapshot = VoucherTemplateSnapshot.parse(List.of(
                Map.of("field_code", "VALUE1", "field_name", "金额", "field_type", "DECIMAL",
                        "required", true, "display_order", 1),
                Map.of("field_code", "VALUE2", "field_name", "日期", "field_type", "DATE",
                        "required", false, "display_order", 2)));

        var unknown = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL,
                TEST_DATE, "未知键", null, null, null, null, null, snapshot, OPERATOR,
                List.of(line(subjectId(), Direction.DEBIT, "100.00", Map.of("VALUEX", "1")),
                        line(subjectId(), Direction.CREDIT, "100.00", Map.of("VALUE1", "100.00"))));
        assertThatThrownBy(() -> postingService.post(unknown))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_ATTRS_UNKNOWN_FIELD"));

        var missing = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL,
                TEST_DATE, "缺必输", null, null, null, null, null, snapshot, OPERATOR,
                List.of(line(subjectId(), Direction.DEBIT, "100.00", Map.of("VALUE2", "2099-01-15")),
                        line(subjectId(), Direction.CREDIT, "100.00", Map.of("VALUE1", "100.00"))));
        assertThatThrownBy(() -> postingService.post(missing))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("POST_ATTRS_REQUIRED_MISSING"));

        long ruleReleaseId = ruleReleaseId();
        long tr = targetRecordId();
        var ok = new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL,
                TEST_DATE, "attrs 往返", null, tr, null, ruleReleaseId, null, snapshot, OPERATOR,
                List.of(line(subjectId(), Direction.DEBIT, "100.00", Map.of("VALUE1", "100.00", "VALUE2", "2099-01-15")),
                        line(subjectId(), Direction.CREDIT, "100.00", Map.of("VALUE1", "100.00", "VALUE2", "2099-01-15"))));
        var result = postingService.post(ok);

        var lines = postingService.queryLines(result.voucherId());
        assertThat(lines).hasSize(2);
        Map<String, String> attrs = JSON.readValue(lines.get(0).attrs(),
                new TypeReference<Map<String, String>>() { });
        // 红线 1：金额以十进制字符串承载；日期 yyyy-MM-dd（API 契约）
        assertThat(attrs).containsEntry("VALUE1", "100.00").containsEntry("VALUE2", "2099-01-15");
    }

    // ------------------------------------------------------------- 原子编号直测

    @Test
    void 序列原子分配_并发不重号() throws Exception {
        int threads = 32;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Long> seqs = new CopyOnWriteArrayList<>();
        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    seqs.add(sequenceMapper.allocate("default", VoucherFamily.SYS, TEST_MONTH));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

        assertThat(seqs).doesNotHaveDuplicates().hasSize(threads);
        assertThat(new TreeSet<>(seqs).last()).isEqualTo(threads);
    }

    // ------------------------------------------------------------- 夹具

    private VoucherDraft systemDraft(LocalDate date) {
        return systemDraft(date, VoucherFamily.SYS);
    }

    private VoucherDraft systemDraft(LocalDate date, VoucherFamily family) {
        long subjectId = subjectId();
        long ruleReleaseId = ruleReleaseId();
        long targetRecordId = targetRecordId();
        return new VoucherDraft(SourceType.SYSTEM, family, EntryKind.NORMAL, date,
                "成交凭证 " + uuid(), null, null, null, ruleReleaseId, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "100.00", targetRecordId, ruleReleaseId),
                        line(subjectId, Direction.CREDIT, "100.00", targetRecordId, ruleReleaseId)));
    }

    private VoucherDraft systemDraft(LocalDate date, VoucherFamily family, long targetRecordId, long eventId) {
        long subjectId = subjectId();
        long ruleReleaseId = ruleReleaseId();
        return new VoucherDraft(SourceType.SYSTEM, family, EntryKind.NORMAL, date,
                "成交凭证 " + uuid(), null, targetRecordId, eventId, ruleReleaseId, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "100.00", targetRecordId, ruleReleaseId),
                        line(subjectId, Direction.CREDIT, "100.00", targetRecordId, ruleReleaseId)));
    }

    /** 手工凭证：MAN 族、行不关联目标记录与规则快照，保存后 PENDING + INACTIVE */
    private VoucherDraft manualDraft(LocalDate date) {
        long subjectId = subjectId();
        return new VoucherDraft(SourceType.MANUAL, VoucherFamily.MAN, EntryKind.NORMAL, date,
                "手工凭证 " + uuid(), null, null, null, null, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "100.00"),
                        line(subjectId, Direction.CREDIT, "100.00")));
    }

    private VoucherDraft reversalDraft(long original) {
        long subjectId = subjectId();
        long ruleReleaseId = ruleReleaseId();
        return new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.REVERSAL,
                TEST_DATE, "红冲 " + uuid(), original, null, null, ruleReleaseId, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "-100.00", targetRecordId(), ruleReleaseId),
                        line(subjectId, Direction.CREDIT, "-100.00", targetRecordId(), ruleReleaseId)));
    }

    private EntryLineDraft line(long subjectId, Direction direction, String amount) {
        return new EntryLineDraft(subjectId, "PT-" + uuid(), "测试科目", direction,
                new BigDecimal(amount), "CNY", null, null, null);
    }

    private EntryLineDraft line(long subjectId, Direction direction, String amount,
                                Long targetRecordId, Long ruleReleaseId) {
        return new EntryLineDraft(subjectId, "PT-" + uuid(), "测试科目", direction,
                new BigDecimal(amount), "CNY", targetRecordId, ruleReleaseId, null);
    }

    private EntryLineDraft line(long subjectId, Direction direction, String amount, Map<String, String> attrs) {
        return new EntryLineDraft(subjectId, "PT-" + uuid(), "测试科目", direction,
                new BigDecimal(amount), "CNY", targetRecordId(), ruleReleaseId(), attrs);
    }

    private EntryLineDraft line(long subjectId, Direction direction, String amount,
                                long targetRecordId, long ruleReleaseId, Map<String, String> attrs) {
        return new EntryLineDraft(subjectId, "PT-" + uuid(), "测试科目", direction,
                new BigDecimal(amount), "CNY", targetRecordId, ruleReleaseId, attrs);
    }

    private long subjectId() {
        String code = "PT" + uuid();
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                VALUES (?, '测试科目', 3, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN')
                """, code);
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, code);
    }

    private long targetRecordId() {
        String bizNo = "PT-" + uuid();
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, DATE '2099-01-15', 'NEW',
                        (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, bizNo, "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + uuid());
        return jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, bizNo);
    }

    private long ruleReleaseId() {
        // 同一配置线 (config_type, config_id) 内 version_no 唯一（uk_rule_release_version），顺序递增
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, content_hash,
                                          effective_from, operator)
                SELECT 'accounting_event', 990001, COALESCE(MAX(version_no), 0) + 1,
                       '{"test": true}', 'it-hash', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'accounting_event' AND config_id = 990001
                """);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_id = 990001", Long.class);
    }

    private void insertVoucherHead(String voucherNo, EntryKind entryKind, SourceType sourceType) {
        jdbc.update("""
                INSERT INTO voucher (voucher_no, voucher_family, accounting_date, accounting_month,
                                     review_status, effective_status, reversal_status, source_type, entry_kind, summary, created_by)
                VALUES (?, 'SYS', DATE '2099-01-15', ?, 'NOT_REQUIRED', 'EFFECTIVE', 'NONE', ?, ?, '直插兜底测试', 'it-core')
                """, voucherNo, TEST_MONTH, sourceType.name(), entryKind.name());
    }

    private void insertEntryLine(long voucherId, int lineNo, long subjectId, Direction direction, BigDecimal amount) {
        long ruleReleaseId = ruleReleaseId();
        long targetRecordId = targetRecordId();
        jdbc.update("""
                INSERT INTO entry_line (voucher_id, line_no, subject_id, subject_code, subject_name,
                                        direction, amount, currency, target_record_id, rule_release_id)
                VALUES (?, ?, ?, 'PT-DIRECT', '直插科目', ?, ?, 'CNY', ?, ?)
                """, voucherId, lineNo, subjectId, direction.name(), amount, targetRecordId, ruleReleaseId);
    }

    private void insertEntryLineWithoutSource(long voucherId, long subjectId, Direction direction, BigDecimal amount) {
        jdbc.update("""
                INSERT INTO entry_line (voucher_id, line_no, subject_id, subject_code, subject_name,
                                        direction, amount, currency)
                VALUES (?, 1, ?, 'PT-DIRECT', '直插科目', ?, ?, 'CNY')
                """, voucherId, subjectId, direction.name(), amount);
    }

    private static long parseSequence(String voucherNo) {
        return Long.parseLong(voucherNo.substring(voucherNo.lastIndexOf('-') + 1));
    }

    private static String uuid() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
