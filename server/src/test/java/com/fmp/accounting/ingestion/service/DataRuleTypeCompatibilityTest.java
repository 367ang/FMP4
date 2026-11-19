package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 数据规则字段相容性与常数解析规则单元测试（P3-06）。
 *
 * <p>覆盖 {@link DataRuleService} 静态规则：来源/目标类型相容（issue #10 验收项 2）、
 * 来源/目标长度/精度相容（V18 目标字段元数据，防执行期截断/精度丢失）、
 * 常数按目标类型解析（账务红线第 1 条：金额十进制字符串，禁浮点）、
 * 单行规则校验明细（取值方式联动缺失/符号适用范围）。
 */
class DataRuleTypeCompatibilityTest {

    // ===== 类型相容 =====

    @Test
    void 同型直传五类全部相容() {
        for (String type : List.of("CHAR", "NUMBER", "DECIMAL", "DATE", "BOOLEAN")) {
            assertThat(DataRuleService.isTypeCompatible(type, type))
                    .as("同型直传：%s → %s", type, type)
                    .isTrue();
        }
    }

    @Test
    void 数值族无损直传与字符串解析例外相容() {
        assertThat(DataRuleService.isTypeCompatible("NUMBER", "DECIMAL")).isTrue();
        assertThat(DataRuleService.isTypeCompatible("CHAR", "DECIMAL")).isTrue();
        assertThat(DataRuleService.isTypeCompatible("CHAR", "DATE")).isTrue();
    }

    @Test
    void 其余异型组合全部拒绝() {
        // DECIMAL→NUMBER 可能丢小数；DATE/BOOLEAN 与其他类型互转语义不明
        List<String[]> rejected = List.of(
                new String[]{"DECIMAL", "NUMBER"},
                new String[]{"DATE", "CHAR"},
                new String[]{"BOOLEAN", "CHAR"},
                new String[]{"CHAR", "NUMBER"},
                new String[]{"CHAR", "BOOLEAN"},
                new String[]{"NUMBER", "CHAR"},
                new String[]{"NUMBER", "DATE"},
                new String[]{"DECIMAL", "DATE"},
                new String[]{"DATE", "DECIMAL"},
                new String[]{"BOOLEAN", "DECIMAL"});
        for (String[] pair : rejected) {
            assertThat(DataRuleService.isTypeCompatible(pair[0], pair[1]))
                    .as("异型拒绝：%s → %s", pair[0], pair[1])
                    .isFalse();
        }
    }

    // ===== 长度/精度相容（V18 目标字段元数据） =====

    @Test
    void 来源长度未超目标长度通过() {
        // 目标 biz_no CHAR(128)（V14 target_record 实际列定义）← 来源 CHAR(64)
        assertThat(rule("biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1",
                meta("biz_no", "CHAR", 128, null), sourceField("bizNo", "CHAR", 64, null)))
                .isEmpty();
        // 来源未声明长度（接口字段可空）不校验
        assertThat(rule("biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1",
                meta("biz_no", "CHAR", 128, null), sourceField("bizNo", "CHAR", null, null)))
                .isEmpty();
    }

    @Test
    void 来源长度超出目标长度拒绝() {
        assertThat(rule("biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1",
                meta("biz_no", "CHAR", 128, null), sourceField("bizNo", "CHAR", 200, null)))
                .anySatisfy(err -> {
                    assertThat(err.get("rule")).isEqualTo("LENGTH_EXCEEDED");
                    assertThat(err.get("message")).contains("200").contains("128");
                });
    }

    @Test
    void 来源精度未超目标精度通过_超出拒绝() {
        // 目标 amount NUMERIC(28,2)（V14 实际列定义）
        assertThat(rule("amount", "SOURCE_FIELD", "amount", null, null, "+1",
                meta("amount", "DECIMAL", null, 2), sourceField("amount", "DECIMAL", null, 2)))
                .isEmpty();
        assertThat(rule("amount", "SOURCE_FIELD", "amount", null, null, "+1",
                meta("amount", "DECIMAL", null, 2), sourceField("amount", "DECIMAL", null, 4)))
                .anySatisfy(err -> {
                    assertThat(err.get("rule")).isEqualTo("PRECISION_EXCEEDED");
                    assertThat(err.get("message")).contains("4").contains("2");
                });
        // 目标精度未配置（空 = 不校验）
        assertThat(rule("amount", "SOURCE_FIELD", "amount", null, null, "+1",
                meta("amount", "DECIMAL", null, null), sourceField("amount", "DECIMAL", null, 4)))
                .isEmpty();
    }

    // ===== 常数解析 =====

    @Test
    void 常数按目标类型解析通过() {
        assertThat(DataRuleService.constantParsable("任意文本", "CHAR")).isTrue();
        assertThat(DataRuleService.constantParsable("100", "NUMBER")).isTrue();
        assertThat(DataRuleService.constantParsable("-100", "NUMBER")).isTrue();
        assertThat(DataRuleService.constantParsable("150.25", "DECIMAL")).isTrue();
        assertThat(DataRuleService.constantParsable("-150.25", "DECIMAL")).isTrue();
        assertThat(DataRuleService.constantParsable("2026-01-31", "DATE")).isTrue();
        assertThat(DataRuleService.constantParsable("true", "BOOLEAN")).isTrue();
        assertThat(DataRuleService.constantParsable("false", "BOOLEAN")).isTrue();
    }

    @Test
    void 常数非法值拒绝_禁浮点与科学计数() {
        assertThat(DataRuleService.constantParsable("abc", "DECIMAL")).isFalse();
        assertThat(DataRuleService.constantParsable("1.5E+2", "DECIMAL")).isFalse();
        assertThat(DataRuleService.constantParsable("1.5.2", "DECIMAL")).isFalse();
        assertThat(DataRuleService.constantParsable("", "DECIMAL")).isFalse();
        assertThat(DataRuleService.constantParsable("1.5", "NUMBER")).isFalse();
        assertThat(DataRuleService.constantParsable("2026/01/31", "DATE")).isFalse();
        assertThat(DataRuleService.constantParsable("2026-13-01", "DATE")).isFalse();
        assertThat(DataRuleService.constantParsable("TRUE", "BOOLEAN")).isFalse();
        assertThat(DataRuleService.constantParsable("1", "BOOLEAN")).isFalse();
    }

    // ===== 单行规则校验明细 =====

    @Test
    void 取值方式联动缺失逐项报错() {
        assertThat(rule("amount", "SOURCE_FIELD", null, null, null, "+1",
                meta("amount", "DECIMAL", null, 2), null))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("SOURCE_FIELD_REQUIRED"));
        assertThat(rule("currency", "CONSTANT", null, null, null, "+1",
                meta("currency", "CHAR", 16, null), null))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("CONSTANT_VALUE_REQUIRED"));
        assertThat(rule("currency", "MAPPING", null, null, null, "+1",
                meta("currency", "CHAR", 16, null), null))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("MAPPING_DEF_REQUIRED"));
    }

    @Test
    void 符号负一仅DECIMAL目标可配() {
        assertThat(rule("amount", "CONSTANT", null, "150.00", null, "-1",
                meta("amount", "DECIMAL", null, 2), null))
                .isEmpty();
        assertThat(rule("biz_no", "CONSTANT", null, "B001", null, "-1",
                meta("biz_no", "CHAR", 128, null), null))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("SYMBOL_NOT_ALLOWED"));
    }

    @Test
    void 常数不可按目标类型解析报错() {
        assertThat(rule("amount", "CONSTANT", null, "abc", null, "+1",
                meta("amount", "DECIMAL", null, 2), null))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("CONSTANT_VALUE_UNPARSABLE"));
        assertThat(rule("trans_date", "CONSTANT", null, "2026/01/01", null, "+1",
                meta("trans_date", "DATE", null, null), null))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("CONSTANT_VALUE_UNPARSABLE"));
        // 目标类型未知（不在白名单）时类型规则跳过，交给上下文校验报告白名单错误
        assertThat(rule("not_a_field", "CONSTANT", null, "abc", null, "+1", null, null))
                .isEmpty();
    }

    @Test
    void 来源目标类型不相容报错() {
        assertThat(rule("biz_no", "SOURCE_FIELD", "amount", null, null, "+1",
                meta("biz_no", "CHAR", 128, null), sourceField("amount", "DECIMAL", null, 2)))
                .anySatisfy(err -> assertThat(err.get("rule")).isEqualTo("SOURCE_TARGET_TYPE_INCOMPATIBLE"));
        // 相容组合不报错
        assertThat(rule("amount", "SOURCE_FIELD", "amount", null, null, "+1",
                meta("amount", "DECIMAL", null, 2), sourceField("amount", "DECIMAL", null, 2)))
                .isEmpty();
        assertThat(rule("amount", "SOURCE_FIELD", "amount", null, null, "+1",
                meta("amount", "DECIMAL", null, 2), sourceField("amount", "CHAR", 64, null)))
                .isEmpty();
    }

    /** 构造负载并执行单行规则校验（targetMeta/sourceField 模拟上下文预查结果） */
    private static List<Map<String, String>> rule(String targetField, String sourceType,
                                                  String sourceFieldCode, String constantValue,
                                                  Long mappingDefId, String symbol,
                                                  FilterFieldMeta targetMeta, InterfaceFieldDef sourceField) {
        DataRuleService.FieldPayload payload = DataRuleService.FieldPayload.of(
                targetField, sourceType, sourceFieldCode, constantValue, mappingDefId, symbol, false, 0);
        return DataRuleService.fieldRuleErrors(payload, targetMeta, sourceField);
    }

    /** 目标字段元数据（对照 V14 实际列定义的长度/精度） */
    private static FilterFieldMeta meta(String fieldName, String fieldType, Integer length, Integer precision) {
        return new FilterFieldMeta(1L, fieldName, fieldType, null, length, precision);
    }

    /** 来源字段行（绑定接口字段定义，含声明长度/精度） */
    private static InterfaceFieldDef sourceField(String fieldCode, String fieldType,
                                                 Integer length, Integer precision) {
        return new InterfaceFieldDef(null, null, fieldCode, null, "LINE", fieldType,
                null, length, precision, null, null, null, null, null, null, null);
    }
}
