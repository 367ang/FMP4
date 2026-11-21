package com.fmp.accounting.rule.service;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;

/**
 * 事件来源集成测试目标数据 fixture（P4-01BE）：按 V14 数据链造
 * ingest_request → interface_header → interface_line → target_record → tgt_pay_order。
 * 业务键带随机前缀，多次执行互不影响。
 */
final class EventSourceItData {

    private EventSourceItData() {
    }

    /**
     * 造一行 PAY_ORDER 目标（含来源链），返回 target_record.id。
     */
    static Long createTargetRow(JdbcTemplate jdbc, String bizNo, String accountingDate,
                                String amount, String direction) {
        jdbc.update(
                "INSERT INTO ingest_request (source_system, interface_code, payload_hash, payload) "
                        + "VALUES ('IT-RULE', 'PAY_ORDER', ?, '{}'::jsonb)",
                "hash-" + bizNo);
        Long requestId = jdbc.queryForObject(
                "SELECT id FROM ingest_request WHERE payload_hash = ?", Long.class, "hash-" + bizNo);
        jdbc.update(
                "INSERT INTO interface_header (request_id, interface_code, source_system) "
                        + "SELECT ?, 'PAY_ORDER', 'IT-RULE'",
                requestId);
        Long headerId = jdbc.queryForObject(
                "SELECT id FROM interface_header WHERE request_id = ?", Long.class, requestId);
        jdbc.update(
                "INSERT INTO interface_line (header_id, interface_code, biz_no, source_record_key, line_payload) "
                        + "VALUES (?, 'PAY_ORDER', ?, ?, '{}'::jsonb)",
                headerId, bizNo, "PAYMENT|PAY_ORDER|" + bizNo);
        Long lineId = jdbc.queryForObject(
                "SELECT id FROM interface_line WHERE source_record_key = ?", Long.class,
                "PAYMENT|PAY_ORDER|" + bizNo);
        jdbc.update("""
                        INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                                   source_line_id, source_record_key, source_version, source_payload_hash)
                        VALUES ('PAY_ORDER', ?, CAST(? AS DATE), 'NEW', ?, ?, 1, ?)""",
                bizNo, accountingDate, lineId, "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + bizNo);
        jdbc.update("""
                        INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction)
                        SELECT id, accounting_date, ?, ? FROM target_record WHERE source_record_key = ?""",
                new BigDecimal(amount), direction, "PAYMENT|PAY_ORDER|" + bizNo);
        return jdbc.queryForObject(
                "SELECT id FROM target_record WHERE source_record_key = ?", Long.class,
                "PAYMENT|PAY_ORDER|" + bizNo);
    }
}
