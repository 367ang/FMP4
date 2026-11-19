package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.service.MappingExecutor.MappingItemSnapshot;
import com.fmp.accounting.rule.service.MappingExecutor.MappingResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 映射执行纯函数单元测试（P3-07 / issue #11：数据规则 MAPPING 取值的唯一执行实现）。
 * 覆盖四种取值方式的解析语义与错误明细（预览与执行单源复用，见 ConfigPreviewService）。
 */
class MappingExecutorTest {

    /** 值集快照解析表：valueSetId=10 → {CNY→人民币, USD→美元} */
    private static final Map<Long, Map<String, String>> VALUE_SET_LABELS =
            Map.of(10L, Map.of("CNY", "人民币", "USD", "美元"));

    @Test
    void SOURCE取来源字段值_缺失记明细且目标值为null() {
        MappingResult result = MappingExecutor.execute(
                List.of(new MappingItemSnapshot("direction", "SOURCE", "payDirection", null, null, null)),
                Map.of("payDirection", "PAY"), VALUE_SET_LABELS);

        assertThat(result.hasErrors()).isFalse();
        assertThat(result.values()).containsEntry("direction", "PAY");
    }

    @Test
    void SOURCE缺失来源字段_错误定位目标字段() {
        MappingResult result = MappingExecutor.execute(
                List.of(new MappingItemSnapshot("direction", "SOURCE", "payDirection", null, null, null)),
                Map.of(), VALUE_SET_LABELS);

        assertThat(result.hasErrors()).isTrue();
        assertThat(result.errors().get(0).targetField()).isEqualTo("direction");
        assertThat(result.errors().get(0).rule()).isEqualTo("SOURCE_FIELD_MISSING");
        assertThat(result.values()).containsEntry("direction", null);
    }

    @Test
    void CONSTANT直接使用常数值() {
        MappingResult result = MappingExecutor.execute(
                List.of(new MappingItemSnapshot("direction", "CONSTANT", null, "PAY", null, null)),
                Map.of(), VALUE_SET_LABELS);

        assertThat(result.hasErrors()).isFalse();
        assertThat(result.values()).containsEntry("direction", "PAY");
    }

    @Test
    void VALUESET按来源字段值匹配itemCode返回itemLabel() {
        MappingResult result = MappingExecutor.execute(
                List.of(new MappingItemSnapshot("currency", "VALUESET", "currency", null, 10L, null)),
                Map.of("currency", "CNY"), VALUE_SET_LABELS);

        assertThat(result.hasErrors()).isFalse();
        assertThat(result.values()).containsEntry("currency", "人民币");
    }

    @Test
    void VALUESET未命中记明细_目标值为null() {
        MappingResult result = MappingExecutor.execute(
                List.of(new MappingItemSnapshot("currency", "VALUESET", "currency", null, 10L, null)),
                Map.of("currency", "EUR"), VALUE_SET_LABELS);

        assertThat(result.hasErrors()).isTrue();
        assertThat(result.errors().get(0).targetField()).isEqualTo("currency");
        assertThat(result.errors().get(0).rule()).isEqualTo("VALUE_SET_ITEM_NOT_MATCHED");
        assertThat(result.values()).containsEntry("currency", null);
    }

    @Test
    void VALUESET缺省用目标字段名查找_兼容既有数据() {
        MappingResult result = MappingExecutor.execute(
                List.of(new MappingItemSnapshot("currency", "VALUESET", null, null, 10L, null)),
                Map.of("currency", "USD"), VALUE_SET_LABELS);

        assertThat(result.hasErrors()).isFalse();
        assertThat(result.values()).containsEntry("currency", "美元");
    }

    @Test
    void CONCAT按片段顺序拼接_数值以文本形式参与() {
        MappingResult result = MappingExecutor.execute(
                List.of(new MappingItemSnapshot("biz_no", "CONCAT", "bizNo", "-SN", null, 1)),
                Map.of("bizNo", 20261101), VALUE_SET_LABELS);

        assertThat(result.hasErrors()).isFalse();
        assertThat(result.values()).containsEntry("biz_no", "20261101-SN");
    }

    @Test
    void CONCAT缺失来源无常数时输出为null并记明细() {
        MappingResult result = MappingExecutor.execute(
                List.of(new MappingItemSnapshot("biz_no", "CONCAT", "missing", null, null, 1)),
                Map.of(), VALUE_SET_LABELS);

        // 缺失来源记明细 + 无常数可拼 → 输出 null
        assertThat(result.errors().get(0).rule()).isEqualTo("SOURCE_FIELD_MISSING");
        assertThat(result.values()).containsEntry("biz_no", null);
    }

    @Test
    void 多行映射按序执行_各行独立互不中断() {
        MappingResult result = MappingExecutor.execute(
                List.of(new MappingItemSnapshot("currency", "VALUESET", "currency", null, 10L, null),
                        new MappingItemSnapshot("direction", "SOURCE", "payDirection", null, null, null),
                        new MappingItemSnapshot("biz_no", "CONSTANT", null, "PAY001", null, null)),
                Map.of("currency", "CNY"), VALUE_SET_LABELS);

        assertThat(result.values()).containsEntry("currency", "人民币")
                .containsEntry("biz_no", "PAY001");
        // currency 命中、direction 缺失来源、biz_no 常数：错误只承载缺失来源行
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).targetField()).isEqualTo("direction");
    }

    @Test
    void 取值方式非法防御性记明细_不中断其余行() {
        MappingResult result = MappingExecutor.execute(
                List.of(new MappingItemSnapshot("weird", "UNKNOWN", null, null, null, null),
                        new MappingItemSnapshot("biz_no", "CONSTANT", null, "X", null, null)),
                Map.of(), VALUE_SET_LABELS);

        assertThat(result.errors().get(0).rule()).isEqualTo("VALUE_METHOD_INVALID");
        assertThat(result.errors().get(0).targetField()).isEqualTo("weird");
        assertThat(result.values()).containsEntry("biz_no", "X");
    }
}
