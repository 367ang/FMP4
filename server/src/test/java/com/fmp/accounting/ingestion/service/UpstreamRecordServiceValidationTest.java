package com.fmp.accounting.ingestion.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 发布版本字段值验证器单元测试（P3-08，§11.3 验证口径）：
 * 必输、类型（含 DECIMAL 防浮点红线）、长度/精度、枚举、唯一键齐备、一次性完整明细。
 */
class UpstreamRecordServiceValidationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 测试字段集：bizNo(CHAR 唯一键1) transDate(DATE 唯一键2) amount(DECIMAL p=2) currency(CHAR 值集) memo(CHAR 可选) */
    private static final List<InterfaceFieldDef> LINE_FIELDS = List.of(
            field("bizNo", "LINE", "CHAR", true, 64, null, null, true, 1),
            field("transDate", "LINE", "DATE", true, null, null, null, true, 2),
            field("amount", "LINE", "DECIMAL", true, null, 2, null, false, null),
            field("currency", "LINE", "CHAR", true, 8, null, "CURRENCY", false, null),
            field("memo", "LINE", "CHAR", false, 32, null, null, false, null));

    private static final Map<String, Set<String>> VALUE_SETS = Map.of("CURRENCY", Set.of("CNY", "USD"));

    @Test
    void 完整合规报文通过且零错误() throws Exception {
        var values = MAPPER.readTree("""
                {"bizNo":"PAY001","transDate":"2026-11-01","amount":"1000.00","currency":"CNY"}""");
        var result = UpstreamRecordService.validateAndNormalize("LINE", values, LINE_FIELDS, VALUE_SETS);

        assertThat(result.errors()).isEmpty();
        assertThat(result.normalized().toString())
                .contains("\"amount\":\"1000.00\"")
                .contains("\"bizNo\":\"PAY001\"")
                .contains("\"currency\":\"CNY\"");
        // 可选字段缺省不写入规范化值
        assertThat(result.normalized().has("memo")).isFalse();
    }

    @Test
    void 必输与唯一键字段缺失一次性完整返回() throws Exception {
        var values = MAPPER.readTree("{}");
        var result = UpstreamRecordService.validateAndNormalize("LINE", values, LINE_FIELDS, VALUE_SETS);

        // 一次性完整错误：bizNo(必输+唯一键)、transDate(必输+唯一键)、amount(必输)、currency(必输)
        assertThat(result.errors()).extracting(e -> e.get("rule"))
                .containsExactlyInAnyOrder("REQUIRED", "UNIQUE_KEY_FIELD_REQUIRED",
                        "REQUIRED", "UNIQUE_KEY_FIELD_REQUIRED",
                        "REQUIRED", "REQUIRED");
        assertThat(result.errors()).extracting(e -> e.get("fieldCode"))
                .containsExactlyInAnyOrder("bizNo", "bizNo", "transDate", "transDate", "amount", "currency");
    }

    @Test
    void 金额收到JSON数字拒绝_必须十进制字符串() throws Exception {
        // 防浮点红线：JSON number 字面量 → TYPE_INVALID
        var floatLike = MAPPER.readTree("{\"amount\":1000.00}");
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", floatLike, LINE_FIELDS, VALUE_SETS).errors())
                .anySatisfy(e -> assertThat(e.get("rule")).isEqualTo("TYPE_INVALID"));

        // 整数字面量同样拒绝（金额类型只有十进制字符串一种合法形态）
        var intLike = MAPPER.readTree("{\"amount\":1000}");
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", intLike, LINE_FIELDS, VALUE_SETS).errors())
                .anySatisfy(e -> assertThat(e.get("rule")).isEqualTo("TYPE_INVALID"));

        // 合法：字符串可解析 BigDecimal（补齐其余必输字段）
        var textLike = MAPPER.readTree("""
                {"bizNo":"B1","transDate":"2026-11-01","amount":"1000.00","currency":"CNY"}""");
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", textLike, LINE_FIELDS, VALUE_SETS).errors())
                .isEmpty();
    }

    @Test
    void 金额非十进制字符串与小数位超精度拒绝() throws Exception {
        var invalid = MAPPER.readTree("{\"amount\":\"1,000.00\"}");
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", invalid, LINE_FIELDS, VALUE_SETS).errors())
                .anySatisfy(e -> assertThat(e.get("rule")).isEqualTo("TYPE_INVALID"));

        var overPrecision = MAPPER.readTree("{\"amount\":\"1.999\"}");
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", overPrecision, LINE_FIELDS, VALUE_SETS).errors())
                .anySatisfy(e -> assertThat(e.get("rule")).isEqualTo("PRECISION_EXCEEDED"));
    }

    @Test
    void 日期与布尔与整数类型校验() throws Exception {
        var badDate = MAPPER.readTree("""
                {"bizNo":"B1","transDate":"2026/11/01","amount":"1.00","currency":"CNY"}""");
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", badDate, LINE_FIELDS, VALUE_SETS).errors())
                .anySatisfy(e -> assertThat(e.get("rule")).isEqualTo("TYPE_INVALID"));

        // NUMBER 整数字段：浮点/字符串拒绝（验证字段集外独立构造）
        List<InterfaceFieldDef> numberFields = List.of(field("count", "LINE", "NUMBER", true, 5, null, null, false, null));
        var okNumber = MAPPER.readTree("{\"count\":12}");
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", okNumber, numberFields, VALUE_SETS).errors())
                .isEmpty();
        var floatNumber = MAPPER.readTree("{\"count\":1.5}");
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", floatNumber, numberFields, VALUE_SETS).errors())
                .anySatisfy(e -> assertThat(e.get("rule")).isEqualTo("TYPE_INVALID"));
        var overLengthNumber = MAPPER.readTree("{\"count\":123456}");
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", overLengthNumber, numberFields, VALUE_SETS).errors())
                .anySatisfy(e -> assertThat(e.get("rule")).isEqualTo("LENGTH_EXCEEDED"));
    }

    @Test
    void 字符超长与枚举值不在值集拒绝() throws Exception {
        var overLength = MAPPER.readTree("""
                {"bizNo":"%s","transDate":"2026-11-01","amount":"1.00","currency":"CNY"}"""
                .formatted("B".repeat(65)));
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", overLength, LINE_FIELDS, VALUE_SETS).errors())
                .anySatisfy(e -> assertThat(e.get("rule")).isEqualTo("LENGTH_EXCEEDED"));

        var notInSet = MAPPER.readTree("""
                {"bizNo":"B1","transDate":"2026-11-01","amount":"1.00","currency":"EUR"}""");
        assertThat(UpstreamRecordService.validateAndNormalize("LINE", notInSet, LINE_FIELDS, VALUE_SETS).errors())
                .anySatisfy(e -> {
                    assertThat(e.get("rule")).isEqualTo("VALUE_NOT_IN_SET");
                    assertThat(e.get("message")).contains("CURRENCY");
                });
    }

    @Test
    void 头字段同口径校验且空白值视为缺失() throws Exception {
        List<InterfaceFieldDef> headerFields = List.of(field("headerOrg", "HEADER", "CHAR", true, 16, null, null, false, null));
        var blank = MAPPER.readTree("{\"headerOrg\":\"   \"}");
        assertThat(UpstreamRecordService.validateAndNormalize("HEADER", blank, headerFields, VALUE_SETS).errors())
                .anySatisfy(e -> assertThat(e.get("rule")).isEqualTo("REQUIRED"));
        var ok = MAPPER.readTree("{\"headerOrg\":\"ORG01\"}");
        assertThat(UpstreamRecordService.validateAndNormalize("HEADER", ok, headerFields, VALUE_SETS).errors())
                .isEmpty();
    }

    @Test
    void 错误明细包装扩展记录索引与字段路径() {
        // 行级：recordIndex 1 起、fieldPath=records[i].<fieldCode>（数组下标与报文 0 起下标一致）
        List<Map<String, String>> rowFieldErrors = List.of(
                InterfaceDefService.fieldError("amount", "TYPE_INVALID", "DECIMAL 字段须为 JSON 字符串：amount"),
                InterfaceDefService.fieldError("currency", "VALUE_NOT_IN_SET", "字段值不在值集 CURRENCY 内"));
        assertThat(UpstreamRecordService.wrapFieldErrors(rowFieldErrors, 3, "records[2]")).satisfiesExactly(
                e -> {
                    assertThat(e.get("recordIndex")).isEqualTo(3);
                    assertThat(e.get("fieldPath")).isEqualTo("records[2].amount");
                    assertThat(e.get("fieldCode")).isEqualTo("amount");
                    assertThat(e.get("rule")).isEqualTo("TYPE_INVALID");
                },
                e -> {
                    assertThat(e.get("recordIndex")).isEqualTo(3);
                    assertThat(e.get("fieldPath")).isEqualTo("records[2].currency");
                });

        // 头级：recordIndex=0、fieldPath=header.<fieldCode>
        assertThat(UpstreamRecordService.wrapFieldErrors(
                List.of(InterfaceDefService.fieldError("headerOrg", "REQUIRED", "头字段必输：headerOrg")),
                0, "header")).satisfiesExactly(
                e -> {
                    assertThat(e.get("recordIndex")).isEqualTo(0);
                    assertThat(e.get("fieldPath")).isEqualTo("header.headerOrg");
                });

        // 请求级错误（无字段归属）：fieldCode/fieldPath 落 pathPrefix 本身，recordIndex 不归属记录
        assertThat(UpstreamRecordService.wrapFieldErrors(
                List.of(InterfaceDefService.fieldError("", "VALUES_INVALID", "值须为 JSON 对象")),
                2, "records[1]")).satisfiesExactly(e -> {
            assertThat(e.get("fieldCode")).isEqualTo("");
            assertThat(e.get("fieldPath")).isEqualTo("records[1]");
        });
    }

    /** 测试字段定义（InterfaceFieldDef record 的非关键位填 null） */
    private static InterfaceFieldDef field(String fieldCode, String scope, String fieldType, boolean required,
                                           Integer length, Integer precision, String valueSetCode,
                                           boolean uniqueKeyFlag, Integer uniqueKeyOrder) {
        return new InterfaceFieldDef(null, null, fieldCode, fieldCode, scope, fieldType, required,
                length, precision, valueSetCode, uniqueKeyFlag, uniqueKeyFlag ? uniqueKeyOrder : null,
                null, null, null, null);
    }
}
