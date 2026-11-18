package com.fmp.accounting.ingestion.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SourceRecordKeyBuilder} 单元测试（P3-05：组合唯一键顺序与确定性）。
 *
 * <p>纯 domain 逻辑，不依赖数据库；覆盖：按 uniqueKeyOrder 升序拼接、
 * 固定分隔符、不参与字段被过滤、缺省值按空串、同输入同输出。
 */
class SourceRecordKeyBuilderTest {

    private static InterfaceFieldDef field(String fieldCode, boolean uniqueKeyFlag, Integer uniqueKeyOrder) {
        return new InterfaceFieldDef(1L, 1L, fieldCode, fieldCode + "名称", "LINE", "CHAR",
                false, 64, null, null, uniqueKeyFlag, uniqueKeyOrder, 0, 0L, null, null);
    }

    @Test
    void 按业务唯一键序号升序拼接字段值() {
        // 声明顺序故意打乱：transDate(2) 在 bizNo(1) 之前，拼接仍按序号 bizNo|transDate
        var fields = List.of(
                field("transDate", true, 2),
                field("bizNo", true, 1),
                field("amount", false, null));

        String key = SourceRecordKeyBuilder.build(fields,
                Map.of("bizNo", "PAY20261101001", "transDate", "2026-11-01", "amount", "1000.00"));

        assertThat(key).isEqualTo("PAY20261101001|2026-11-01");
    }

    @Test
    void 组合顺序改变则key不同() {
        var bizNoFirst = List.of(field("bizNo", true, 1), field("direction", true, 2));
        var directionFirst = List.of(field("bizNo", true, 2), field("direction", true, 1));
        var values = Map.of("bizNo", "PAY001", "direction", "PAY");

        assertThat(SourceRecordKeyBuilder.build(bizNoFirst, values))
                .isEqualTo("PAY001|PAY")
                .isNotEqualTo(SourceRecordKeyBuilder.build(directionFirst, values));
    }

    @Test
    void 不参与唯一键的字段被过滤() {
        var fields = List.of(
                field("bizNo", true, 1),
                field("memo", false, null),
                field("amount", false, null));

        assertThat(SourceRecordKeyBuilder.build(fields, Map.of("bizNo", "B1", "memo", "备注", "amount", "9.99")))
                .isEqualTo("B1");
    }

    @Test
    void 缺省字段值按空串参与拼接() {
        var fields = List.of(field("bizNo", true, 1), field("lineNo", true, 2));

        // lineNo 未提供（缺省）按空串：key 以分隔符结尾，长度确定
        assertThat(SourceRecordKeyBuilder.build(fields, Map.of("bizNo", "B1")))
                .isEqualTo("B1|");
        // lineNo 显式为 null（如 HashMap 允许）同样按空串
        var valuesWithNull = new java.util.HashMap<String, String>();
        valuesWithNull.put("bizNo", "B1");
        valuesWithNull.put("lineNo", null);
        assertThat(SourceRecordKeyBuilder.build(fields, valuesWithNull))
                .isEqualTo("B1|");
    }

    @Test
    void 同输入生成相同key且无参与字段返回空串() {
        var fields = List.of(field("bizNo", true, 1));
        var values = Map.of("bizNo", "B1");

        assertThat(SourceRecordKeyBuilder.build(fields, values))
                .isEqualTo(SourceRecordKeyBuilder.build(fields, values));

        assertThat(SourceRecordKeyBuilder.build(List.of(field("memo", false, null)), values))
                .isEmpty();
    }
}
