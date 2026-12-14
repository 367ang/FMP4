package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.infra.AccountingAttemptMapper;
import com.fmp.accounting.accounting.infra.ReleaseSnapshotMapper;
import com.fmp.accounting.accounting.domain.AccountingAttempt;
import com.fmp.accounting.accounting.api.EventRecordListResponse;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.shared.api.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 事件账务查询链路集成测试（P4-12）：状态过滤与分页、remark 完整、处理历史穿透、
 * 原单穿透至接口行（E取消：B → 取消接口行）、跨度守卫。
 */
class EventAccountingQueryIT extends AbstractPostingIT {

    private static final long EVENT_ID = 995001L;

    @Autowired
    private EventAccountingQueryService queryService;
    @Autowired
    private ReleaseSnapshotMapper releaseSnapshotMapper;
    @Autowired
    private AccountingAttemptMapper attemptMapper;

    @BeforeEach
    void cleanAndSeed() {
        jdbc.update("DELETE FROM target_record_history");
        jdbc.update("DELETE FROM tgt_pay_order");
        jdbc.update("DELETE FROM tgt_pay_order_cancel");
        jdbc.update("DELETE FROM target_record WHERE target_type IN ('PAY_ORDER', 'PAY_ORDER_CANCEL')");
        // 事件最新冻结快照（dependency.eventSource.targetType 定位记录集，红线 4）
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', ?, COALESCE(MAX(version_no), 0) + 1,
                       '{"code":"EV-Q","reverseBaseOriginal":false}'::jsonb,
                       '{"eventSource":{"id":1,"code":"ES-Q","sourceMode":"TARGET_TABLE",
                                       "targetType":"PAY_ORDER","baseView":"v_tgt_pay_order"}}'::jsonb,
                       'q-hash', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'accounting_event' AND config_id = ?
                """, EVENT_ID, EVENT_ID);
    }

    private long createOrder(String status, int day, String bizNo) {
        long lineId = jdbc.queryForObject("SELECT min(id) FROM interface_line", Long.class);
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash, remark)
                VALUES ('PAY_ORDER', ?, ?, ?, ?, ?, 1, ?, ?)
                """, bizNo, LocalDate.of(2099, 1, day), status, lineId,
                "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + uuid(),
                "失败原因示例 " + bizNo);
        return jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, bizNo);
    }

    // ------------------------------------------------------------- 列表（§4.2）

    @Test
    void 事件账务列表_状态过滤与分页() {
        long generated = createOrder("GENERATED", 5, "ORD-Q1-" + uuid());
        long error = createOrder("GENERATED_ERROR", 10, "ORD-Q2-" + uuid());
        long reversed = createOrder("REV_GENERATED", 15, "ORD-Q3-" + uuid());

        // 全量（3 条）
        var all = queryService.page(EVENT_ID, LocalDate.of(2099, 1, 1),
                LocalDate.of(2099, 1, 31), null, null, null, null, 1, 20);
        assertThat(all.total()).isEqualTo(3);

        // 状态过滤：仅 GENERATED_ERROR
        var onlyError = queryService.page(EVENT_ID, LocalDate.of(2099, 1, 1),
                LocalDate.of(2099, 1, 31), "GENERATED_ERROR", null, null, null, 1, 20);
        assertThat(onlyError.total()).isEqualTo(1);

        // remark 完整随行（错误定位口径）
        var firstRow = onlyError.list().get(0);
        assertThat(firstRow.remark()).contains("失败原因示例");

        // bizNo 精确过滤
        var byBiz = queryService.page(EVENT_ID, LocalDate.of(2099, 1, 1),
                LocalDate.of(2099, 1, 31), null, firstRow.bizNo(), null, null, 1, 20);
        assertThat(byBiz.total()).isEqualTo(1);

        // 分页 pageSize=2 第二页剩 1 条
        var p2 = queryService.page(EVENT_ID, LocalDate.of(2099, 1, 1),
                LocalDate.of(2099, 1, 31), null, null, null, null, 2, 2);
        assertThat(p2.list().size()).isEqualTo(1);

        // 跨度守卫（32 天）
        assertThatThrownBy(() -> queryService.page(EVENT_ID, LocalDate.of(2099, 1, 1),
                LocalDate.of(2099, 2, 1), null, null, null, null, 1, 20))
                .isInstanceOf(BizException.class)
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo("ACC_QUERY_SPAN_TOO_LARGE"));
    }

    @Test
    void 事件账务列表_排序白名单升降序与默认序() {
        String bizA = "ORD-SORT-A-" + uuid();
        String bizB = "ORD-SORT-B-" + uuid();
        String bizC = "ORD-SORT-C-" + uuid();
        // 日期序与业务单号序刻意错开：A/C/B 为 5/10/15 日；bizNo 升序 A < B < C
        createOrder("GENERATED", 5, bizA);
        createOrder("GENERATED", 15, bizB);
        createOrder("GENERATED", 10, bizC);

        // 全空 = 默认会计日期倒序（15 日 B 在先）
        List<String> defaultBizNos = queryService.page(EVENT_ID, LocalDate.of(2099, 1, 1),
                LocalDate.of(2099, 1, 31), null, null, null, null, 1, 20)
                .list().stream().map(EventRecordListResponse::bizNo).toList();
        assertThat(defaultBizNos.indexOf(bizB)).isLessThan(defaultBizNos.indexOf(bizA));

        // 业务单号升/降序（与日期序错开，证明排序确实生效）
        var asc = queryService.page(EVENT_ID, LocalDate.of(2099, 1, 1), LocalDate.of(2099, 1, 31),
                null, null, "bizNo", "asc", 1, 20).list().stream().map(EventRecordListResponse::bizNo).toList();
        assertThat(asc).containsSubsequence(bizA, bizB, bizC);
        var desc = queryService.page(EVENT_ID, LocalDate.of(2099, 1, 1), LocalDate.of(2099, 1, 31),
                null, null, "bizNo", "desc", 1, 20).list().stream().map(EventRecordListResponse::bizNo).toList();
        assertThat(desc).containsSubsequence(bizC, bizB, bizA);

        // 会计日期升序（5 日 A 在先）
        List<String> dateAscBizNos = queryService.page(EVENT_ID, LocalDate.of(2099, 1, 1),
                LocalDate.of(2099, 1, 31), null, null, "accountingDate", "asc", 1, 20)
                .list().stream().map(EventRecordListResponse::bizNo).toList();
        assertThat(dateAscBizNos.indexOf(bizA)).isLessThan(dateAscBizNos.indexOf(bizB));

        // 账务状态升降序（全部 GENERATED 并列，只断言有序返回）
        assertThat(queryService.page(EVENT_ID, LocalDate.of(2099, 1, 1), LocalDate.of(2099, 1, 31),
                null, null, "status", "asc", 1, 20).list()).isNotEmpty();
    }

    // ------------------------------------------------------------- 穿透（§6.2/§8.3）

    @Test
    void 处理历史与接口行穿透() {
        long aId = createOrder("GENERATED_ERROR", 10, "ORD-Q4-" + uuid());
        // 处理历史（append-only）：真实批次行（attempt.batch_id FK）+ 两条 attempt
        String releaseId = String.valueOf(releaseSnapshotMapper.selectLatestReleaseId("accounting_event", EVENT_ID));
        jdbc.update("INSERT INTO batch_job (job_type, status) VALUES ('ACCOUNTING_GENERATION', 'RUNNING')");
        long batchId = jdbc.queryForObject("SELECT max(id) FROM batch_job", Long.class);
        jdbc.update("INSERT INTO accounting_batch (batch_id, release_id, accounting_event_id, accounting_date_from, "
                        + "accounting_date_to, request_id, created_by) VALUES (?, ?, ?, ?, ?, ?, 'it-core')",
                batchId, Long.parseLong(releaseId), EVENT_ID, TEST_DATE, TEST_DATE, "rb-q-" + uuid());
        attemptMapper.insert(new AccountingAttempt(null, batchId, aId, Long.parseLong(releaseId),
                AccountingAttempt.FAILED, "原单不存在（关联键 biz_no=…）", null, null));
        attemptMapper.insert(new AccountingAttempt(null, batchId, aId, Long.parseLong(releaseId),
                AccountingAttempt.SUCCEEDED, "入账完成", null, null));

        var detail = queryService.detail(EVENT_ID, aId);
        assertThat(detail.attempts().size()).isEqualTo(2);
        // remark 完整（含首条失败定位）
        assertThat(detail.attempts().get(0).remark()).contains("原单不存在");

        // 原单穿透至接口行（E取消：B → 取消接口行；此处 PAY_ORDER 记录穿透至来源接口行）
        var sourceLine = queryService.sourceLine(EVENT_ID, aId);
        assertThat(sourceLine.interfaceCode()).isEqualTo("PAY_ORDER");
        assertThat(sourceLine.lineStatus()).isNotNull();
    }
}
