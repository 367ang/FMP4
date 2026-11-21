package com.fmp.accounting.posting.domain;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 凭证表结构快照字段行（03BE 事件级冻结快照的凭证表结构清单，与 V10 voucher_template_field 列名对齐）。
 *
 * <p>契约（2026-11-22 定稿）：JSON 键为 field_code / field_name / field_type / required / length /
 * precision / summary_method / reversal_flag / display_order，列表按 display_order 固定顺序序列化
 * （CanonicalJson 依赖稳定行序）；{@code fieldType} 五值 CHAR / NUMBER / DECIMAL / DATE / BOOLEAN。
 *
 * <p>{@code parse} 只接受「字段清单列表」这一边界——rule_release.content_json 的顶层结构由调用方
 * （执行批快照加载）提取，posting 不解释快照其余内容。
 */
public record VoucherTemplateSnapshot(
        String fieldCode,
        String fieldName,
        String fieldType,
        Boolean required,
        Integer length,
        Integer precision,
        String summaryMethod,
        Boolean reversalFlag,
        Integer displayOrder) {

    public static List<VoucherTemplateSnapshot> parse(List<Map<String, Object>> fieldList) {
        if (fieldList == null) {
            return List.of();
        }
        return fieldList.stream()
                .map(VoucherTemplateSnapshot::parseOne)
                .sorted(Comparator.comparingInt(f -> f.displayOrder == null ? Integer.MAX_VALUE : f.displayOrder))
                .toList();
    }

    private static VoucherTemplateSnapshot parseOne(Map<String, Object> item) {
        return new VoucherTemplateSnapshot(
                str(item.get("field_code")),
                str(item.get("field_name")),
                str(item.get("field_type")),
                bool(item.get("required")),
                integer(item.get("length")),
                integer(item.get("precision")),
                str(item.get("summary_method")),
                bool(item.get("reversal_flag")),
                integer(item.get("display_order")));
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static Boolean bool(Object value) {
        return value == null ? null : (Boolean) value;
    }

    private static Integer integer(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }
}
