package com.fmp.accounting.posting.service;

import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryKind;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherFamily;
import com.fmp.accounting.shared.support.TestDb;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * posting 集成测试公共夹具（真实 PostgreSQL，TestDb 直连本地 fmp_dev；P4-07/08 共用）。
 *
 * <p>数据隔离：posting 属主表（投影三表 + entry_line / voucher / voucher_sequence）测试库中整体清理；
 * subject / target_record / rule_release 沿用 P2 约定以随机前缀隔离、残留无害。
 */
@SpringBootTest
public abstract class AbstractPostingIT {

    /** 专用测试月（远离业务期间，与真实凭证互不干扰） */
    protected static final String TEST_MONTH = "209901";
    protected static final LocalDate TEST_DATE = LocalDate.of(2099, 1, 15);
    protected static final String OPERATOR = "it-core";

    @Autowired
    protected JdbcTemplate jdbc;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        // 并发用例需 >2 连接，不用 TestDb.apply（其连接池压至 2），数据源指向不变
        r.add("spring.datasource.url", TestDb::url);
        r.add("spring.datasource.username", TestDb::username);
        r.add("spring.datasource.password", TestDb::password);
        r.add("spring.datasource.hikari.maximum-pool-size", () -> "16");
        r.add("spring.datasource.hikari.minimum-idle", () -> "2");
        // worker 显式开启：执行批测试依赖显式 tick 同步认领处理（P4-06）；
        // posting 其余用例不建批次，后台循环空转无害
        r.add("fmp.job.worker.enabled", () -> "true");
        r.add("fmp.job.scheduler.enabled", () -> "true");
        // 临时适配：多分支共用本地 PG 时（如并行分支的 V23~V28 已先行执行），本分支无对应文件，
        // Flyway 校验失败——仅测试上下文忽略缺失记录；CI 全新容器无此场景、无影响；分支合并后自然失效
        r.add("spring.flyway.ignore-migration-patterns", () -> "*:missing");
    }

    @BeforeEach
    void cleanPostingTables() {
        cleanAll();
    }

    /** 测试后同样清理：posting 属主表 + 本夹具自建批次（voucher.batch_id FK 会挡住 job 模块测试清表） */
    @AfterEach
    void cleanAfterPostingTables() {
        cleanAll();
    }

    private void cleanAll() {
        // 先把本夹具 jobType 的非终态批次压为终态：阻断 @Scheduled worker 继续认领
        // （上下文启用真实运行循环的 IT——AccountingBatchIT/RollbackIT——清理与调度器并发，
        //  否则 worker 在子表删除后、batch_job 删除前补写 job_run/voucher 触发 FK 违规，CI 偶发）
        jdbc.update("UPDATE batch_job SET status='FAILED' WHERE job_type IN "
                + "('ACCOUNTING_REVERSAL', 'ACCOUNTING_GENERATION', 'ACCOUNTING_ROLLBACK') "
                + "AND status NOT IN ('SUCCEEDED', 'FAILED')");
        jdbc.update("DELETE FROM projection_ledger");
        jdbc.update("DELETE FROM entry_daily_summary");
        jdbc.update("DELETE FROM subject_daily_activity");
        deleteBatchChildren();
        jdbc.update("DELETE FROM entry_line");
        jdbc.update("DELETE FROM voucher");
        jdbc.update("DELETE FROM voucher_sequence");
        // 本夹具自建的执行批与红冲批次（残留 PENDING/RUNNING 会被 worker 先认领，阻塞新批次）；
        // job 模块其他 job_type 的数据不动。
        // batch_job 删除带重试：worker 在途 tick 仍可能补写子表行（FK 挡删除），重删子表后重试收敛
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                jdbc.update("DELETE FROM batch_job WHERE job_type IN "
                        + "('ACCOUNTING_REVERSAL', 'ACCOUNTING_GENERATION', 'ACCOUNTING_ROLLBACK')");
                break;
            } catch (DataIntegrityViolationException e) {
                if (attempt == 3) {
                    throw e;
                }
                deleteBatchChildren();
                jdbc.update("DELETE FROM entry_line");
                jdbc.update("DELETE FROM voucher");
                try {
                    Thread.sleep(300);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("清理重试被中断", ie);
                }
            }
        }
        ensureFixtureInterfaceLine();
    }

    /** batch_job 的 FK 子表（V3 job_run/batch_item/job_permit、V34 accounting_batch/attempt）按依赖序删除 */
    private void deleteBatchChildren() {
        jdbc.update("DELETE FROM accounting_attempt");
        jdbc.update("DELETE FROM accounting_batch");
        jdbc.update("DELETE FROM batch_item");
        jdbc.update("DELETE FROM job_run");
        jdbc.update("DELETE FROM job_permit");
    }

    /**
     * 干净库（独立测试库）无 V14 legacy seed：夹具自建一条接口行（幂等），
     * 供 target_record.source_line_id 非空约束引用。
     */
    private void ensureFixtureInterfaceLine() {
        // 干净库无 V14 legacy seed：夹具自建 ingest_request → interface_header → interface_line 链（幂等）
        jdbc.update("""
                INSERT INTO ingest_request (source_system, interface_code, idempotency_key,
                                            payload_hash, payload, status)
                SELECT 'it-core', 'PAY_ORDER', 'IT-FIXTURE-REQUEST', 'it-fixture-hash', '{}'::jsonb, 'RECEIVED'
                WHERE NOT EXISTS (SELECT 1 FROM ingest_request
                                  WHERE interface_code = 'PAY_ORDER' AND idempotency_key = 'IT-FIXTURE-REQUEST')
                """);
        jdbc.update("""
                INSERT INTO interface_header (request_id, interface_code, source_system, header_values, status)
                SELECT r.id, 'PAY_ORDER', 'it-core', '{}'::jsonb, 'RECEIVED'
                FROM ingest_request r
                WHERE r.interface_code = 'PAY_ORDER' AND r.idempotency_key = 'IT-FIXTURE-REQUEST'
                  AND NOT EXISTS (SELECT 1 FROM interface_header h WHERE h.request_id = r.id)
                """);
        jdbc.update("""
                INSERT INTO interface_line (header_id, interface_code, line_no, biz_no, source_record_key, line_payload)
                SELECT h.id, 'PAY_ORDER', 1, 'it-fixture', 'IT|PAY_ORDER|it-fixture', '{}'::jsonb
                FROM interface_header h
                WHERE h.interface_code = 'PAY_ORDER' AND h.source_system = 'it-core'
                  AND NOT EXISTS (SELECT 1 FROM interface_line l WHERE l.header_id = h.id)
                """);
    }

    // ------------------------------------------------------------- 夹具

    protected VoucherDraft systemDraft(LocalDate date) {
        long subjectId = subjectId();
        long ruleReleaseId = ruleReleaseId();
        long targetRecordId = targetRecordId();
        return new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.NORMAL, date,
                "成交凭证 " + uuid(), null, null, null, ruleReleaseId, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "100.00", targetRecordId, ruleReleaseId),
                        line(subjectId, Direction.CREDIT, "100.00", targetRecordId, ruleReleaseId)));
    }

    protected VoucherDraft systemDraft(LocalDate date, VoucherFamily family, long targetRecordId, long eventId) {
        long subjectId = subjectId();
        long ruleReleaseId = ruleReleaseId();
        return new VoucherDraft(SourceType.SYSTEM, family, EntryKind.NORMAL, date,
                "成交凭证 " + uuid(), null, targetRecordId, eventId, ruleReleaseId, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "100.00", targetRecordId, ruleReleaseId),
                        line(subjectId, Direction.CREDIT, "100.00", targetRecordId, ruleReleaseId)));
    }

    /** 手工凭证：MAN 族、行不关联目标记录与规则快照，保存后 PENDING + INACTIVE */
    protected VoucherDraft manualDraft(LocalDate date) {
        long subjectId = subjectId();
        return new VoucherDraft(SourceType.MANUAL, VoucherFamily.MAN, EntryKind.NORMAL, date,
                "手工凭证 " + uuid(), null, null, null, null, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "100.00"),
                        line(subjectId, Direction.CREDIT, "100.00")));
    }

    protected VoucherDraft reversalDraft(long original) {
        long subjectId = subjectId();
        long ruleReleaseId = ruleReleaseId();
        return new VoucherDraft(SourceType.SYSTEM, VoucherFamily.SYS, EntryKind.REVERSAL,
                TEST_DATE, "红冲 " + uuid(), original, null, null, ruleReleaseId, null, null, OPERATOR,
                List.of(line(subjectId, Direction.DEBIT, "-100.00", targetRecordId(), ruleReleaseId),
                        line(subjectId, Direction.CREDIT, "-100.00", targetRecordId(), ruleReleaseId)));
    }

    /** 科目快照固定值（同一 subject_id 的分录快照一致，与真实生成路径对齐） */
    private static final String FIXTURE_SUBJECT_CODE = "PT-FIXTURE";
    private static final String FIXTURE_SUBJECT_NAME = "测试科目";

    protected EntryLineDraft line(long subjectId, Direction direction, String amount) {
        return new EntryLineDraft(subjectId, FIXTURE_SUBJECT_CODE, FIXTURE_SUBJECT_NAME, direction,
                new BigDecimal(amount), "CNY", null, null, null);
    }

    protected EntryLineDraft line(long subjectId, Direction direction, String amount,
                                  Long targetRecordId, Long ruleReleaseId) {
        return new EntryLineDraft(subjectId, FIXTURE_SUBJECT_CODE, FIXTURE_SUBJECT_NAME, direction,
                new BigDecimal(amount), "CNY", targetRecordId, ruleReleaseId, null);
    }

    protected EntryLineDraft line(long subjectId, Direction direction, String amount, Map<String, String> attrs) {
        return new EntryLineDraft(subjectId, FIXTURE_SUBJECT_CODE, FIXTURE_SUBJECT_NAME, direction,
                new BigDecimal(amount), "CNY", targetRecordId(), ruleReleaseId(), attrs);
    }

    protected EntryLineDraft line(long subjectId, Direction direction, String amount,
                                  long targetRecordId, long ruleReleaseId, Map<String, String> attrs) {
        return new EntryLineDraft(subjectId, FIXTURE_SUBJECT_CODE, FIXTURE_SUBJECT_NAME, direction,
                new BigDecimal(amount), "CNY", targetRecordId, ruleReleaseId, attrs);
    }

    protected long subjectId() {
        String code = "PT" + uuid();
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                VALUES (?, '测试科目', 3, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN')
                """, code);
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, code);
    }

    /** 非末级科目（level 可指定），用于末级校验触发器用例 */
    protected long subjectIdWithLevel(int level) {
        String code = "PT" + uuid();
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                VALUES (?, '非末级科目', ?, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN')
                """, code, level);
        return jdbc.queryForObject("SELECT id FROM subject WHERE code = ?", Long.class, code);
    }

    protected long targetRecordId() {
        String bizNo = "PT-" + uuid();
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, DATE '2099-01-15', 'NEW',
                        (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, bizNo, "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + uuid());
        return jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, bizNo);
    }

    protected long ruleReleaseId() {
        // 同一配置线 (config_type, config_id) 内 version_no 唯一（uk_rule_release_version），顺序递增；
        // dependency_json 携带 03BE 定稿 voucherTemplates（红冲取反范围来源，冲销路径可解析）
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', 990001, COALESCE(MAX(version_no), 0) + 1,
                       '{"test": true}',
                       '{"voucherTemplates":[{"id":1,"code":"T-FIXTURE","name":"夹具凭证表","fields":[{"field_code":"AMT","field_name":"金额","field_type":"DECIMAL","reversal_flag":true,"summary_method":"SUM","display_order":1}]}]}'::jsonb,
                       'it-hash', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'accounting_event' AND config_id = 990001
                """);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_id = 990001", Long.class);
    }

    protected void insertVoucherHead(String voucherNo, EntryKind entryKind, SourceType sourceType) {
        jdbc.update("""
                INSERT INTO voucher (voucher_no, voucher_family, accounting_date, accounting_month,
                                     review_status, effective_status, reversal_status, source_type, entry_kind, summary, created_by)
                VALUES (?, 'SYS', DATE '2099-01-15', ?, 'NOT_REQUIRED', 'EFFECTIVE', 'NONE', ?, ?, '直插兜底测试', 'it-core')
                """, voucherNo, TEST_MONTH, sourceType.name(), entryKind.name());
    }

    protected void insertEntryLine(long voucherId, int lineNo, long subjectId, Direction direction, BigDecimal amount) {
        jdbc.update("""
                INSERT INTO entry_line (voucher_id, line_no, subject_id, subject_code, subject_name,
                                        direction, amount, currency, target_record_id, rule_release_id)
                VALUES (?, ?, ?, 'PT-DIRECT', '直插科目', ?, ?, 'CNY', ?, ?)
                """, voucherId, lineNo, subjectId, direction.name(), amount, targetRecordId(), ruleReleaseId());
    }

    protected void insertEntryLineWithoutSource(long voucherId, long subjectId, Direction direction, BigDecimal amount) {
        jdbc.update("""
                INSERT INTO entry_line (voucher_id, line_no, subject_id, subject_code, subject_name,
                                        direction, amount, currency)
                VALUES (?, 1, ?, 'PT-DIRECT', '直插科目', ?, ?, 'CNY')
                """, voucherId, subjectId, direction.name(), amount);
    }

    protected static long parseSequence(String voucherNo) {
        return Long.parseLong(voucherNo.substring(voucherNo.lastIndexOf('-') + 1));
    }

    protected static String uuid() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
