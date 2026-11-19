package com.fmp.accounting.rule.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static java.util.Collections.singletonMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 条件组 AST 求值引擎单元测试（P2-11）。
 *
 * <p>覆盖：全操作符语义（含 BETWEEN 含两端、IN 任一命中、LIKE 通配、CONTAINS 子串、
 * IS_NULL 对 null vs 空串）、嵌套 AND/OR 与短路、空组恒真、
 * 类型不匹配报错、金额 BigDecimal 不丢精度。
 */
class FilterEvaluatorTest {

    private static final FilterFieldMeta AMOUNT = field("amount", "DECIMAL");
    private static final FilterFieldMeta QTY = field("qty", "NUMBER");
    private static final FilterFieldMeta TRANS_DATE = field("trans_date", "DATE");
    private static final FilterFieldMeta DIRECTION = field("direction", "CHAR");
    private static final FilterFieldMeta CURRENCY = field("currency", "CHAR");
    private static final FilterFieldMeta BIZ_NO = field("biz_no", "CHAR");
    private static final FilterFieldMeta FLAG = field("flag", "BOOLEAN");

    private static final List<FilterFieldMeta> METAS = List.of(
            AMOUNT, QTY, TRANS_DATE, DIRECTION, CURRENCY, BIZ_NO, FLAG);

    // ===== EQ/NE =====

    @Test
    void EQ数值按BigDecimal比较不丢精度() {
        // 0.1 + 0.2 用 BigDecimal 精确为 0.3，与 "0.3" 相等且不依赖 scale
        var row = Map.<String, Object>of("amount", new BigDecimal("0.1").add(new BigDecimal("0.2")));
        assertThat(evalSingle(cond(1, 1, "amount", "EQ", "0.3"), row)).isTrue();
        assertThat(evalSingle(cond(1, 1, "amount", "EQ", "0.30"), row)).isTrue();
        assertThat(evalSingle(cond(1, 1, "amount", "NE", "0.3"), row)).isFalse();
        assertThat(evalSingle(cond(1, 1, "amount", "EQ", "0.30000000000000004"), row)).isFalse();
    }

    @Test
    void EQ字符串日期布尔() {
        assertThat(evalSingle(cond(1, 1, "currency", "EQ", "CNY"), Map.of("currency", "CNY"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "currency", "EQ", "CNY"), Map.of("currency", "cny"))).isFalse();

        assertThat(evalSingle(cond(1, 1, "trans_date", "EQ", "2026-01-15"),
                Map.of("trans_date", LocalDate.of(2026, 1, 15)))).isTrue();
        assertThat(evalSingle(cond(1, 1, "trans_date", "EQ", "2026-01-15"),
                Map.of("trans_date", "2026-01-16"))).isFalse();

        assertThat(evalSingle(cond(1, 1, "flag", "EQ", "true"), Map.of("flag", true))).isTrue();
        assertThat(evalSingle(cond(1, 1, "flag", "EQ", "TRUE"), Map.of("flag", true))).isTrue();
        assertThat(evalSingle(cond(1, 1, "flag", "NE", "false"), Map.of("flag", true))).isTrue();
    }

    // ===== GT/GE/LT/LE =====

    @Test
    void 数值有序比较用BigDecimal() {
        assertThat(evalSingle(cond(1, 1, "amount", "GE", "100.00"), Map.of("amount", "100.00"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "amount", "GT", "100.00"), Map.of("amount", "99.99"))).isFalse();
        assertThat(evalSingle(cond(1, 1, "amount", "LT", "100.00"), Map.of("amount", "99.99"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "amount", "LE", "100.00"), Map.of("amount", "100.00"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "qty", "GT", "5"), Map.of("qty", 6L))).isTrue();
    }

    @Test
    void 字符串有序比较按字典序() {
        assertThat(evalSingle(cond(1, 1, "biz_no", "GT", "A100"), Map.of("biz_no", "A101"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "biz_no", "LT", "B"), Map.of("biz_no", "A"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "biz_no", "GE", "A100"), Map.of("biz_no", "A100"))).isTrue();
    }

    @Test
    void 日期有序比较按自然时序() {
        assertThat(evalSingle(cond(1, 1, "trans_date", "GT", "2026-01-01"),
                Map.of("trans_date", LocalDate.of(2026, 1, 2)))).isTrue();
        assertThat(evalSingle(cond(1, 1, "trans_date", "LE", "2026-01-31"),
                Map.of("trans_date", "2026-01-31"))).isTrue();
    }

    // ===== BETWEEN =====

    @Test
    void BETWEEN包含两端_数值() {
        assertThat(evalSingle(cond(1, 1, "amount", "BETWEEN", "100,200"), Map.of("amount", "100"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "amount", "BETWEEN", "100,200"), Map.of("amount", "200"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "amount", "BETWEEN", "100,200"), Map.of("amount", "150.00"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "amount", "BETWEEN", "100,200"), Map.of("amount", "99.99"))).isFalse();
        assertThat(evalSingle(cond(1, 1, "amount", "BETWEEN", "100,200"), Map.of("amount", "200.01"))).isFalse();
    }

    @Test
    void BETWEEN包含两端_字符串与日期() {
        assertThat(evalSingle(cond(1, 1, "biz_no", "BETWEEN", "A,C"), Map.of("biz_no", "A"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "biz_no", "BETWEEN", "A,C"), Map.of("biz_no", "C"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "biz_no", "BETWEEN", "A,C"), Map.of("biz_no", "B"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "biz_no", "BETWEEN", "A,C"), Map.of("biz_no", "D"))).isFalse();

        assertThat(evalSingle(cond(1, 1, "trans_date", "BETWEEN", "2026-01-01,2026-01-31"),
                Map.of("trans_date", LocalDate.of(2026, 1, 1)))).isTrue();
        assertThat(evalSingle(cond(1, 1, "trans_date", "BETWEEN", "2026-01-01,2026-01-31"),
                Map.of("trans_date", LocalDate.of(2026, 1, 31)))).isTrue();
        assertThat(evalSingle(cond(1, 1, "trans_date", "BETWEEN", "2026-01-01,2026-01-31"),
                Map.of("trans_date", LocalDate.of(2025, 12, 31)))).isFalse();
    }

    // ===== IN =====

    @Test
    void IN逗号分隔多值任一命中() {
        assertThat(evalSingle(cond(1, 1, "currency", "IN", "CNY,USD"), Map.of("currency", "USD"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "currency", "IN", "CNY,USD"), Map.of("currency", "EUR"))).isFalse();

        // 数值 IN 用 BigDecimal 等值比较（2 与 2.0 命中）
        assertThat(evalSingle(cond(1, 1, "amount", "IN", "1.00,2,3"), Map.of("amount", "2.0"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "amount", "IN", "1.00,2,3"), Map.of("amount", "4"))).isFalse();
    }

    // ===== LIKE / CONTAINS =====

    @Test
    void LIKE支持百分号通配() {
        assertThat(evalSingle(cond(1, 1, "biz_no", "LIKE", "PO%"), Map.of("biz_no", "PO-2026-001"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "biz_no", "LIKE", "%2026%"), Map.of("biz_no", "PO-2026-001"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "biz_no", "LIKE", "PO%-001"), Map.of("biz_no", "PO-2026-001"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "biz_no", "LIKE", "PO%"), Map.of("biz_no", "XPO"))).isFalse();
    }

    @Test
    void CONTAINS子串包含() {
        assertThat(evalSingle(cond(1, 1, "biz_no", "CONTAINS", "2026"), Map.of("biz_no", "PO-2026-001"))).isTrue();
        assertThat(evalSingle(cond(1, 1, "biz_no", "CONTAINS", "2026"), Map.of("biz_no", "PO-2025-001"))).isFalse();
    }

    // ===== IS_NULL / NOT_NULL =====

    @Test
    void IS_NULL只认null空串不等于null() {
        assertThat(evalSingle(cond(1, 1, "direction", "IS_NULL", null), singletonMap("direction", null))).isTrue();
        assertThat(evalSingle(cond(1, 1, "direction", "IS_NULL", null), Map.of("direction", ""))).isFalse();
        assertThat(evalSingle(cond(1, 1, "direction", "IS_NULL", null), Map.of())).isTrue();

        assertThat(evalSingle(cond(1, 1, "direction", "NOT_NULL", null), singletonMap("direction", null))).isFalse();
        assertThat(evalSingle(cond(1, 1, "direction", "NOT_NULL", null), Map.of("direction", ""))).isTrue();
    }

    @Test
    void 空值不参与大小比较其余操作符判不命中() {
        assertThat(evalSingle(cond(1, 1, "amount", "GT", "100"), singletonMap("amount", null))).isFalse();
        assertThat(evalSingle(cond(1, 1, "amount", "EQ", "100"), singletonMap("amount", null))).isFalse();
        assertThat(evalSingle(cond(1, 1, "currency", "IN", "CNY,USD"), singletonMap("currency", null))).isFalse();
        assertThat(evalSingle(cond(1, 1, "biz_no", "LIKE", "PO%"), singletonMap("biz_no", null))).isFalse();
    }

    // ===== 组逻辑：嵌套 AND/OR 与短路 =====

    @Test
    void 嵌套AND_OR组合求值() {
        // root(AND)：amount >= 100 且 child(OR)：currency=CNY 或 currency=USD
        var root = group(1, null, "AND");
        var child = group(2, 1L, "OR");
        var c1 = cond(1, 1, "amount", "GE", "100", 1);
        var c2 = cond(2, 2, "currency", "EQ", "CNY", 2);
        var c3 = cond(3, 2, "currency", "EQ", "USD", 3);

        assertThat(FilterEvaluator.evaluate(root, List.of(root, child), List.of(c1, c2, c3), METAS,
                Map.of("amount", "150", "currency", "USD"))).isTrue();
        // amount 不满足 → AND 短路，整体 false
        assertThat(FilterEvaluator.evaluate(root, List.of(root, child), List.of(c1, c2, c3), METAS,
                Map.of("amount", "99", "currency", "USD"))).isFalse();
        // amount 满足但 child(OR) 两项皆不满足 → false
        assertThat(FilterEvaluator.evaluate(root, List.of(root, child), List.of(c1, c2, c3), METAS,
                Map.of("amount", "150", "currency", "EUR"))).isFalse();
    }

    @Test
    void OR组短路_遇true不再评估后续会抛错的条件() {
        // qty 行值为 Double：若被评估将抛浮点禁用异常；OR 前置 true 短路后不评估
        var root = group(1, null, "OR");
        var c1 = cond(1, 1, "amount", "EQ", "100", 1);
        var c2 = cond(2, 1, "qty", "GT", "5", 2);

        assertThat(FilterEvaluator.evaluate(root, List.of(root), List.of(c1, c2), METAS,
                Map.of("amount", "100", "qty", 0.3d))).isTrue();
    }

    @Test
    void AND组短路_遇false不再评估后续会抛错的条件() {
        var root = group(1, null, "AND");
        var c1 = cond(1, 1, "amount", "EQ", "100", 1);
        var c2 = cond(2, 1, "qty", "GT", "5", 2);

        assertThat(FilterEvaluator.evaluate(root, List.of(root), List.of(c1, c2), METAS,
                Map.of("amount", "99", "qty", 0.3d))).isFalse();
    }

    @Test
    void 短路未触发时数据行类型非法会抛出() {
        var root = group(1, null, "AND");
        var c1 = cond(1, 1, "amount", "EQ", "100", 1);
        var c2 = cond(2, 1, "qty", "GT", "5", 2);

        assertThatThrownBy(() -> FilterEvaluator.evaluate(root, List.of(root), List.of(c1, c2), METAS,
                Map.of("amount", "100", "qty", 0.3d)))
                .isInstanceOf(FilterEvaluationException.class)
                .hasMessageContaining("禁止浮点");
    }

    @Test
    void 空组按true处理() {
        var andRoot = group(1, null, "AND");
        var orRoot = group(2, null, "OR");

        // 空组（无条件、无子组）→ true：空 AND 恒真元，无条件组不误伤记录
        assertThat(FilterEvaluator.evaluate(andRoot, List.of(andRoot), List.of(), METAS, Map.of())).isTrue();
        assertThat(FilterEvaluator.evaluate(orRoot, List.of(orRoot), List.of(), METAS, Map.of())).isTrue();
    }

    @Test
    void 子组嵌套短路_OR子组遇true跳过后续() {
        var root = group(1, null, "AND");
        var child = group(2, 1L, "OR");
        var c1 = cond(1, 1, "amount", "GE", "100", 1);
        var c2 = cond(2, 2, "currency", "EQ", "CNY", 2);
        var c3 = cond(3, 2, "qty", "GT", "5", 3);

        // child(OR) 中 currency=CNY 命中 → 不再评估 qty（行值为 Double 会抛错）
        assertThat(FilterEvaluator.evaluate(root, List.of(root, child), List.of(c1, c2, c3), METAS,
                Map.of("amount", "100", "currency", "CNY", "qty", 0.3d))).isTrue();
    }

    // ===== 类型检查 =====

    @Test
    void DECIMAL条件值不可解析报错() {
        assertThatThrownBy(() -> evalSingle(cond(1, 1, "amount", "EQ", "abc"), Map.of("amount", "1")))
                .isInstanceOf(FilterEvaluationException.class)
                .extracting(e -> ((FilterEvaluationException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_TYPE_MISMATCH");
    }

    @Test
    void DATE条件值不可解析报错() {
        assertThatThrownBy(() -> evalSingle(cond(1, 1, "trans_date", "EQ", "2026-13-99"), Map.of("trans_date", "2026-01-01")))
                .isInstanceOf(FilterEvaluationException.class)
                .extracting(e -> ((FilterEvaluationException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_TYPE_MISMATCH");
    }

    @Test
    void BOOLEAN条件值非true_false报错() {
        assertThatThrownBy(() -> evalSingle(cond(1, 1, "flag", "EQ", "yes"), Map.of("flag", true)))
                .isInstanceOf(FilterEvaluationException.class)
                .extracting(e -> ((FilterEvaluationException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_TYPE_MISMATCH");
    }

    @Test
    void IN存在不可解析项报错() {
        assertThatThrownBy(() -> evalSingle(cond(1, 1, "qty", "IN", "1,2,x"), Map.of("qty", 1)))
                .isInstanceOf(FilterEvaluationException.class)
                .extracting(e -> ((FilterEvaluationException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_TYPE_MISMATCH");
    }

    @Test
    void 字段不在元数据白名单报错() {
        assertThatThrownBy(() -> evalSingle(cond(1, 1, "evil_col", "EQ", "x"), Map.of("evil_col", "x")))
                .isInstanceOf(FilterEvaluationException.class)
                .extracting(e -> ((FilterEvaluationException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_FIELD_TYPE_UNKNOWN");
    }

    @Test
    void LIKE仅支持CHAR字段() {
        assertThatThrownBy(() -> evalSingle(cond(1, 1, "amount", "LIKE", "%1%"), Map.of("amount", "1")))
                .isInstanceOf(FilterEvaluationException.class)
                .extracting(e -> ((FilterEvaluationException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_TYPE_MISMATCH");
    }

    @Test
    void BOOLEAN不参与大小比较() {
        assertThatThrownBy(() -> evalSingle(cond(1, 1, "flag", "GT", "false"), Map.of("flag", true)))
                .isInstanceOf(FilterEvaluationException.class)
                .extracting(e -> ((FilterEvaluationException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_TYPE_MISMATCH");
    }

    @Test
    void 数据行浮点参与数值比较被拒() {
        assertThatThrownBy(() -> evalSingle(cond(1, 1, "amount", "EQ", "0.3"), Map.of("amount", 0.1 + 0.2)))
                .isInstanceOf(FilterEvaluationException.class)
                .hasMessageContaining("禁止浮点");
    }

    @Test
    void BETWEEN条件值格式非法报错() {
        assertThatThrownBy(() -> evalSingle(cond(1, 1, "amount", "BETWEEN", "100"), Map.of("amount", "150")))
                .isInstanceOf(FilterEvaluationException.class)
                .extracting(e -> ((FilterEvaluationException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_VALUE_FORMAT");
    }

    @Test
    void 非法操作符报错() {
        assertThatThrownBy(() -> evalSingle(cond(1, 1, "amount", "MATCHES", "1"), Map.of("amount", "1")))
                .isInstanceOf(FilterEvaluationException.class)
                .extracting(e -> ((FilterEvaluationException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_INVALID_OPERATOR");
    }

    @Test
    void 非法组logic报错() {
        var root = group(1, null, "XOR");
        assertThatThrownBy(() -> FilterEvaluator.evaluate(root, List.of(root), List.of(), METAS, Map.of()))
                .isInstanceOf(FilterEvaluationException.class)
                .extracting(e -> ((FilterEvaluationException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_INVALID_LOGIC");
    }

    // ===== 辅助 =====

    /** 单条件快速求值：root 为 AND 空壳组，仅含一个叶子条件 */
    private static boolean evalSingle(FilterCondition condition, Map<String, Object> row) {
        var root = group(1, null, "AND");
        return FilterEvaluator.evaluate(root, List.of(root), List.of(condition), METAS, row);
    }

    private static FilterGroup group(long id, Long parentId, String logic) {
        return new FilterGroup(id, "G" + id, "组" + id, logic, parentId, "DRAFT", null, null, null, 0L, null, null);
    }

    private static FilterCondition cond(long id, long groupId, String fieldName, String operator, String value) {
        return cond(id, groupId, fieldName, operator, value, 0);
    }

    private static FilterCondition cond(long id, long groupId, String fieldName, String operator, String value,
                                        int displayOrder) {
        return new FilterCondition(id, groupId, fieldName, operator, value, displayOrder, 0L, null, null);
    }

    private static FilterFieldMeta field(String fieldName, String fieldType) {
        return new FilterFieldMeta(null, fieldName, fieldType, null, null, null);
    }
}
