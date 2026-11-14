package com.fmp.accounting.rule.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 条件组 AST 求值引擎（P2-11）：解释结构化 AST（{@link FilterGroup} + {@link FilterCondition}），
 * 对一行字段值输出布尔命中结果。纯函数、无框架与持久化依赖（概要设计 §5.4：普通条件由后端解释 AST）。
 *
 * <p>操作符语义（概要设计 §4.3）：
 * <ul>
 *   <li>EQ/NE：等值判断；NUMBER/DECIMAL 用 {@link BigDecimal#compareTo}（不丢精度），其余按类型相等。</li>
 *   <li>GT/GE/LT/LE：有序比较；NUMBER/DECIMAL 用 {@link BigDecimal}、DATE 按自然时序、CHAR 按字典序。</li>
 *   <li>BETWEEN：包含两端（账务红线第 7 条：BETWEEN 单独定义为包含起止值）。</li>
 *   <li>IN：逗号分隔多值，任一命中（逐项等值判断）。</li>
 *   <li>LIKE：{@code %} 通配（匹配任意长度子串）；CONTAINS：子串包含。二者仅用于 CHAR 字段。</li>
 *   <li>IS_NULL/NOT_NULL：只按字段值是否为 null 判定，空字符串不等于 null（账务红线第 7 条）。</li>
 * </ul>
 *
 * <p>空值只由 IS_NULL/NOT_NULL 显式处理：其余操作符遇到字段值为 null（含行中缺字段）一律判不命中，
 * 不参与大小比较（账务红线第 7 条）。
 *
 * <p>类型检查：求值前先做一遍类型检查，遍历可达条件——字段类型须在 {@link FilterFieldMeta} 白名单内、
 * 条件值可解析为对应类型（NUMBER/DECIMAL → BigDecimal、DATE → LocalDate、BOOLEAN → true/false、CHAR 原样）、
 * 操作符与字段类型相容（LIKE/CONTAINS 仅 CHAR、BOOLEAN 不参与大小比较）；不合法即抛
 * {@link FilterEvaluationException}（不吞异常）。类型检查只看配置，不检查数据行；行值转换失败在求值阶段抛出。
 *
 * <p>组逻辑：组内子项（叶子条件 + 嵌套子组）按组 logic（AND/OR）短路求值；
 * 空组按 true 处理——空 AND 的恒真元约定（无条件即命中全部），保证「无条件组」不误伤记录。
 */
public final class FilterEvaluator {

    private static final Set<String> AND_OR = Set.of("AND", "OR");

    private static final Set<String> OPERATORS = Set.of(
            "EQ", "NE", "GT", "GE", "LT", "LE", "BETWEEN", "IN", "LIKE", "CONTAINS", "IS_NULL", "NOT_NULL");

    /** 空值操作符：无条件值，只按字段值是否为 null 判定 */
    private static final Set<String> NULL_ONLY_OPERATORS = Set.of("IS_NULL", "NOT_NULL");

    /** 有序比较操作符：CHAR/DATE/NUMBER/DECIMAL 可比较，BOOLEAN 不可比较 */
    private static final Set<String> ORDERED_OPERATORS = Set.of("GT", "GE", "LT", "LE", "BETWEEN");

    private FilterEvaluator() {
    }

    /**
     * 求值条件组 AST。
     *
     * @param root       顶层条件组（{@code parentGroupId == null}），作为求值入口
     * @param groups     全部条件组（须含 root 本身；其余为按 {@code parentGroupId} 挂接的嵌套子组）
     * @param conditions 全部条件叶子（按 {@code groupId} 挂到对应组）
     * @param fieldMetas 字段元数据白名单（fieldName → fieldType）
     * @param row        一行字段值（fieldName → 值；缺字段视为 null）
     * @return 该行是否命中
     */
    public static boolean evaluate(FilterGroup root,
                                   List<FilterGroup> groups,
                                   List<FilterCondition> conditions,
                                   List<FilterFieldMeta> fieldMetas,
                                   Map<String, Object> row) {
        Objects.requireNonNull(row, "row 不可为 null");
        EvaluationContext ctx = prepare(root, groups, conditions, fieldMetas);
        // 短路求值
        return evaluateGroup(root, ctx, row, new HashSet<>());
    }

    /**
     * 逐条件求值（P2-17 样本预览）：遍历全部可达叶子条件并给出独立命中结果，
     * 不参与组短路——预览需要展示每个条件的命中/未命中明细，整体 {@code matched} 由 {@link #evaluate} 给出。
     *
     * <p>与 {@link #evaluate} 共用同一套结构 + 类型检查；任一条件的行值类型非法仍会抛
     * {@link FilterEvaluationException}（预览不吞异常）。
     *
     * @return 按「可达组深度优先、组内显示顺序」排序的逐条件结果
     */
    public static List<ConditionEvaluation> evaluateConditionDetails(FilterGroup root,
                                                                      List<FilterGroup> groups,
                                                                      List<FilterCondition> conditions,
                                                                      List<FilterFieldMeta> fieldMetas,
                                                                      Map<String, Object> row) {
        Objects.requireNonNull(row, "row 不可为 null");
        EvaluationContext ctx = prepare(root, groups, conditions, fieldMetas);

        List<ConditionEvaluation> results = new ArrayList<>();
        for (Long groupId : ctx.reachable()) {
            List<FilterCondition> groupConditions = new ArrayList<>(
                    ctx.conditionsByGroup().getOrDefault(groupId, List.of()));
            groupConditions.sort(Comparator.comparingInt(c -> c.displayOrder() == null ? 0 : c.displayOrder()));
            for (FilterCondition condition : groupConditions) {
                boolean hit = evaluateCondition(condition, ctx.fieldTypeByName(), row);
                results.add(new ConditionEvaluation(groupId, condition.fieldName(), condition.operator(),
                        condition.value(), hit));
            }
        }
        return results;
    }

    /**
     * 求值前准备：构建子组/条件索引、展开可达组并完成结构 + 类型检查（不吞异常）。
     */
    private static EvaluationContext prepare(FilterGroup root,
                                             List<FilterGroup> groups,
                                             List<FilterCondition> conditions,
                                             List<FilterFieldMeta> fieldMetas) {
        Objects.requireNonNull(root, "root 条件组不可为 null");
        Objects.requireNonNull(groups, "groups 不可为 null");
        Objects.requireNonNull(conditions, "conditions 不可为 null");
        Objects.requireNonNull(fieldMetas, "fieldMetas 不可为 null");

        Map<Long, FilterGroup> groupById = new HashMap<>();
        groupById.put(root.id(), root);
        for (FilterGroup group : groups) {
            groupById.put(group.id(), group);
        }

        Map<Long, List<FilterGroup>> childrenByParent = new HashMap<>();
        for (FilterGroup group : groupById.values()) {
            if (group.parentGroupId() != null) {
                childrenByParent.computeIfAbsent(group.parentGroupId(), k -> new ArrayList<>()).add(group);
            }
        }

        Map<Long, List<FilterCondition>> conditionsByGroup = new HashMap<>();
        for (FilterCondition condition : conditions) {
            conditionsByGroup.computeIfAbsent(condition.groupId(), k -> new ArrayList<>()).add(condition);
        }

        Map<String, String> fieldTypeByName = new HashMap<>();
        for (FilterFieldMeta meta : fieldMetas) {
            fieldTypeByName.put(meta.fieldName(), meta.fieldType());
        }

        // 结构 + 类型检查（求值前，不吞异常）：可达组从 root 出发按 parent 关系展开，
        // 校验组 logic 合法、无环，并校验所有可达叶子条件的字段类型与值可解析性。
        Set<Long> reachable = new LinkedHashSet<>();
        collectReachable(root, childrenByParent, reachable, new HashSet<>());
        for (Long groupId : reachable) {
            for (FilterCondition condition : conditionsByGroup.getOrDefault(groupId, List.of())) {
                validateCondition(condition, fieldTypeByName);
            }
        }
        return new EvaluationContext(childrenByParent, conditionsByGroup, fieldTypeByName, reachable);
    }

    /**
     * 求值上下文：一次 prepare 供整体短路求值与逐条件明细共用。
     */
    private record EvaluationContext(
            Map<Long, List<FilterGroup>> childrenByParent,
            Map<Long, List<FilterCondition>> conditionsByGroup,
            Map<String, String> fieldTypeByName,
            Set<Long> reachable) {
    }

    /**
     * 单个条件的命中结果（P2-17 样本预览明细）。
     *
     * @param groupId   条件所属组（定位嵌套路径用）
     * @param fieldName 字段名
     * @param operator  操作符
     * @param value     条件值（IS_NULL/NOT_NULL 时为 {@code null}）
     * @param hit       该条件是否命中
     */
    public record ConditionEvaluation(
            Long groupId,
            String fieldName,
            String operator,
            String value,
            boolean hit) {
    }

    /**
     * 自 root 展开可达组集合：校验 logic 合法并探测 parent 环（结构非法即抛）。
     */
    private static void collectReachable(FilterGroup group,
                                         Map<Long, List<FilterGroup>> childrenByParent,
                                         Set<Long> reachable,
                                         Set<Long> path) {
        requireValidLogic(group);
        if (!path.add(group.id())) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_STRUCTURE_CYCLE",
                    "条件组树存在环：groupId=" + group.id());
        }
        reachable.add(group.id());
        for (FilterGroup child : childrenByParent.getOrDefault(group.id(), List.of())) {
            collectReachable(child, childrenByParent, reachable, path);
        }
        path.remove(group.id());
    }

    private static void requireValidLogic(FilterGroup group) {
        String logic = group.logic() == null ? "AND" : group.logic();
        if (!AND_OR.contains(logic)) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_INVALID_LOGIC",
                    "条件组 logic 须为 AND/OR 之一：groupId=" + group.id() + ", logic=" + logic);
        }
    }

    /**
     * 类型检查：操作符合法 → 字段类型已知 → 操作符与字段类型相容 → 条件值可解析为字段类型。
     */
    private static void validateCondition(FilterCondition condition, Map<String, String> fieldTypeByName) {
        String operator = condition.operator();
        if (!OPERATORS.contains(operator)) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_INVALID_OPERATOR",
                    "非法操作符：" + operator);
        }
        String fieldName = condition.fieldName();
        if (NULL_ONLY_OPERATORS.contains(operator)) {
            // IS_NULL/NOT_NULL 无条件值，也不需要字段类型（只按字段值是否为 null 判定）
            return;
        }
        String fieldType = fieldTypeByName.get(fieldName);
        if (fieldType == null) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_FIELD_TYPE_UNKNOWN",
                    "字段名不在元数据白名单内，无法类型检查：" + fieldName);
        }
        if ((operator.equals("LIKE") || operator.equals("CONTAINS")) && !"CHAR".equals(fieldType)) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_TYPE_MISMATCH",
                    "操作符 " + operator + " 仅支持 CHAR 字段：" + fieldName + "（" + fieldType + "）");
        }
        if ("BOOLEAN".equals(fieldType) && ORDERED_OPERATORS.contains(operator)) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_TYPE_MISMATCH",
                    "BOOLEAN 字段不参与大小比较：" + fieldName + " 不支持 " + operator);
        }
        String value = condition.value();
        if (value == null || value.trim().isEmpty()) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_VALUE_REQUIRED",
                    "操作符 " + operator + " 需要条件值：fieldName=" + fieldName);
        }
        if ("BETWEEN".equals(operator)) {
            parseBetweenValues(value, fieldType, fieldName);
        } else if ("IN".equals(operator)) {
            parseInValues(value, fieldType, fieldName);
        } else {
            parseValue(value, fieldType, fieldName, operator);
        }
    }

    /**
     * 递归求值一个组：组内子项按 logic 短路（AND 遇 false 即停，OR 遇 true 即停）；
     * 空组（无条件、无子组）按 true 处理（空 AND 恒真元）。
     */
    private static boolean evaluateGroup(FilterGroup group,
                                         EvaluationContext ctx,
                                         Map<String, Object> row,
                                         Set<Long> path) {
        requireValidLogic(group);
        if (!path.add(group.id())) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_STRUCTURE_CYCLE",
                    "条件组树存在环：groupId=" + group.id());
        }
        try {
            String logic = group.logic() == null ? "AND" : group.logic();
            boolean isAnd = "AND".equals(logic);

            List<FilterCondition> conditions = new ArrayList<>(
                    ctx.conditionsByGroup().getOrDefault(group.id(), List.of()));
            conditions.sort(Comparator.comparingInt(c -> c.displayOrder() == null ? 0 : c.displayOrder()));

            List<FilterGroup> children = new ArrayList<>(
                    ctx.childrenByParent().getOrDefault(group.id(), List.of()));
            children.sort(Comparator.comparingLong(g -> g.id() == null ? 0L : g.id()));

            // 空组：无条件且无子组 → true（空 AND 恒真元；无条件组不误伤记录）
            if (conditions.isEmpty() && children.isEmpty()) {
                return true;
            }

            for (FilterCondition condition : conditions) {
                boolean hit = evaluateCondition(condition, ctx.fieldTypeByName(), row);
                if (isAnd && !hit) {
                    return false;
                }
                if (!isAnd && hit) {
                    return true;
                }
            }
            for (FilterGroup child : children) {
                boolean hit = evaluateGroup(child, ctx, row, path);
                if (isAnd && !hit) {
                    return false;
                }
                if (!isAnd && hit) {
                    return true;
                }
            }
            // AND 全部命中 → true；OR 全部未命中 → false
            return isAnd;
        } finally {
            path.remove(group.id());
        }
    }

    /**
     * 求值单个叶子条件。行值转换在求值阶段进行：配置已过类型检查，此处失败只可能是数据行类型非法。
     */
    private static boolean evaluateCondition(FilterCondition condition,
                                             Map<String, String> fieldTypeByName,
                                             Map<String, Object> row) {
        String operator = condition.operator();
        String fieldName = condition.fieldName();
        Object raw = row.get(fieldName);

        if ("IS_NULL".equals(operator)) {
            return raw == null;
        }
        if ("NOT_NULL".equals(operator)) {
            return raw != null;
        }
        // 空值只由 IS_NULL/NOT_NULL 处理：其余操作符遇 null（含缺字段）一律不命中
        if (raw == null) {
            return false;
        }

        String fieldType = fieldTypeByName.get(fieldName);
        String value = condition.value();
        return switch (operator) {
            case "EQ" -> equal(parseValue(value, fieldType, fieldName, operator), toRowValue(raw, fieldType, fieldName), fieldType);
            case "NE" -> !equal(parseValue(value, fieldType, fieldName, operator), toRowValue(raw, fieldType, fieldName), fieldType);
            // 有序比较方向：字段值(行值) 与 条件值 比较；compare(a,b)=a.compareTo(b)
            case "GT" -> compare(parseValue(value, fieldType, fieldName, operator), toRowValue(raw, fieldType, fieldName), fieldType) < 0;
            case "GE" -> compare(parseValue(value, fieldType, fieldName, operator), toRowValue(raw, fieldType, fieldName), fieldType) <= 0;
            case "LT" -> compare(parseValue(value, fieldType, fieldName, operator), toRowValue(raw, fieldType, fieldName), fieldType) > 0;
            case "LE" -> compare(parseValue(value, fieldType, fieldName, operator), toRowValue(raw, fieldType, fieldName), fieldType) >= 0;
            case "BETWEEN" -> between(value, raw, fieldType, fieldName);
            case "IN" -> in(value, raw, fieldType, fieldName);
            case "LIKE" -> likeMatch(value, (String) toRowValue(raw, fieldType, fieldName));
            case "CONTAINS" -> ((String) toRowValue(raw, fieldType, fieldName)).contains(value);
            default -> throw new FilterEvaluationException("RULE_FILTER_EVAL_INVALID_OPERATOR",
                    "非法操作符：" + operator);
        };
    }

    private static boolean between(String value, Object raw, String fieldType, String fieldName) {
        String[] parts = value.split(",", -1);
        if (parts.length != 2) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_VALUE_FORMAT",
                    "BETWEEN 条件值须为两值以半角逗号分隔：" + value);
        }
        String loText = parts[0].trim();
        String hiText = parts[1].trim();
        if (loText.isEmpty() || hiText.isEmpty()) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_VALUE_FORMAT",
                    "BETWEEN 条件值须为两值以半角逗号分隔：" + value);
        }
        Object lo = parseValue(loText, fieldType, fieldName, "BETWEEN");
        Object hi = parseValue(hiText, fieldType, fieldName, "BETWEEN");
        Object rowValue = toRowValue(raw, fieldType, fieldName);
        // 包含两端：lo <= rowValue <= hi
        return compare(lo, rowValue, fieldType) <= 0 && compare(rowValue, hi, fieldType) <= 0;
    }

    private static boolean in(String value, Object raw, String fieldType, String fieldName) {
        String[] parts = value.split(",", -1);
        Object rowValue = toRowValue(raw, fieldType, fieldName);
        for (String part : parts) {
            String item = part.trim();
            if (item.isEmpty()) {
                throw new FilterEvaluationException("RULE_FILTER_EVAL_VALUE_FORMAT",
                        "IN 条件值须为逗号分隔的多个值，且不得有空项：" + value);
            }
            if (equal(parseValue(item, fieldType, fieldName, "IN"), rowValue, fieldType)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 等值判断：NUMBER/DECIMAL 用 {@link BigDecimal#compareTo}（避免 scale 差异），其余类型用 {@link Object#equals}。
     */
    private static boolean equal(Object conditionValue, Object rowValue, String fieldType) {
        if ("NUMBER".equals(fieldType) || "DECIMAL".equals(fieldType)) {
            return ((BigDecimal) conditionValue).compareTo((BigDecimal) rowValue) == 0;
        }
        return conditionValue.equals(rowValue);
    }

    /**
     * 有序比较：NUMBER/DECIMAL 用 {@link BigDecimal#compareTo}、DATE 自然时序、CHAR 字典序；BOOLEAN 不可比较。
     */
    private static int compare(Object conditionValue, Object rowValue, String fieldType) {
        return switch (fieldType) {
            case "NUMBER", "DECIMAL" -> ((BigDecimal) conditionValue).compareTo((BigDecimal) rowValue);
            case "DATE" -> ((LocalDate) conditionValue).compareTo((LocalDate) rowValue);
            case "CHAR" -> ((String) conditionValue).compareTo((String) rowValue);
            default -> throw new FilterEvaluationException("RULE_FILTER_EVAL_TYPE_MISMATCH",
                    "字段类型 " + fieldType + " 不支持大小比较");
        };
    }

    /**
     * 条件值解析为字段类型（求值前类型检查 + 求值时共用）。
     */
    private static Object parseValue(String text, String fieldType, String fieldName, String operator) {
        try {
            return switch (fieldType) {
                case "CHAR" -> text;
                case "NUMBER", "DECIMAL" -> new BigDecimal(text.trim());
                case "DATE" -> LocalDate.parse(text.trim());
                case "BOOLEAN" -> parseBooleanText(text.trim(), fieldName);
                default -> throw new FilterEvaluationException("RULE_FILTER_EVAL_FIELD_TYPE_UNKNOWN",
                        "未知字段类型：" + fieldType + "（fieldName=" + fieldName + "）");
            };
        } catch (FilterEvaluationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_TYPE_MISMATCH",
                    "条件值无法解析为字段类型 " + fieldType + "：" + fieldName + " " + operator + " '" + text
                            + "'（" + e.getClass().getSimpleName() + ": " + e.getMessage() + "）");
        }
    }

    private static void parseBetweenValues(String value, String fieldType, String fieldName) {
        String[] parts = value.split(",", -1);
        if (parts.length != 2 || parts[0].trim().isEmpty() || parts[1].trim().isEmpty()) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_VALUE_FORMAT",
                    "BETWEEN 条件值须为两值以半角逗号分隔：" + value);
        }
        parseValue(parts[0].trim(), fieldType, fieldName, "BETWEEN");
        parseValue(parts[1].trim(), fieldType, fieldName, "BETWEEN");
    }

    private static void parseInValues(String value, String fieldType, String fieldName) {
        String[] parts = value.split(",", -1);
        for (String part : parts) {
            if (part.trim().isEmpty()) {
                throw new FilterEvaluationException("RULE_FILTER_EVAL_VALUE_FORMAT",
                        "IN 条件值须为逗号分隔的多个值，且不得有空项：" + value);
            }
            parseValue(part.trim(), fieldType, fieldName, "IN");
        }
    }

    private static boolean parseBooleanText(String text, String fieldName) {
        if ("true".equalsIgnoreCase(text)) {
            return true;
        }
        if ("false".equalsIgnoreCase(text)) {
            return false;
        }
        throw new FilterEvaluationException("RULE_FILTER_EVAL_TYPE_MISMATCH",
                "BOOLEAN 字段值须为 true/false：" + fieldName + " 实际为 '" + text + "'");
    }

    /**
     * 行值转换为字段类型。条件值已在求值前完成类型检查，行值转换失败属数据行类型非法。
     */
    private static Object toRowValue(Object raw, String fieldType, String fieldName) {
        try {
            return switch (fieldType) {
                case "CHAR" -> raw instanceof String s ? s : String.valueOf(raw);
                case "NUMBER", "DECIMAL" -> toBigDecimal(raw);
                case "DATE" -> toLocalDate(raw);
                case "BOOLEAN" -> toBoolean(raw, fieldName);
                default -> throw new FilterEvaluationException("RULE_FILTER_EVAL_FIELD_TYPE_UNKNOWN",
                        "未知字段类型：" + fieldType + "（fieldName=" + fieldName + "）");
            };
        } catch (FilterEvaluationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_TYPE_MISMATCH",
                    "字段值无法解析为字段类型 " + fieldType + "：" + fieldName + " = " + raw
                            + "（" + e.getClass().getSimpleName() + ": " + e.getMessage() + "）");
        }
    }

    /**
     * 数值统一为 {@link BigDecimal}：整型/字符串/BigDecimal 直接转换；
     * 拒绝浮点（float/double）参与比较——账务红线第 1 条：禁止浮点参与任何账务计算。
     */
    private static BigDecimal toBigDecimal(Object raw) {
        if (raw instanceof BigDecimal bd) {
            return bd;
        }
        if (raw instanceof Byte || raw instanceof Short || raw instanceof Integer || raw instanceof Long) {
            return BigDecimal.valueOf(((Number) raw).longValue());
        }
        if (raw instanceof String s) {
            return new BigDecimal(s.trim());
        }
        if (raw instanceof Float || raw instanceof Double) {
            throw new FilterEvaluationException("RULE_FILTER_EVAL_TYPE_MISMATCH",
                    "禁止浮点参与数值比较，金额/数值请使用 BigDecimal 或十进制字符串：" + raw);
        }
        throw new FilterEvaluationException("RULE_FILTER_EVAL_TYPE_MISMATCH",
                "数值字段值类型不受支持：" + raw.getClass().getName());
    }

    private static LocalDate toLocalDate(Object raw) {
        if (raw instanceof LocalDate date) {
            return date;
        }
        if (raw instanceof java.sql.Date date) {
            return date.toLocalDate();
        }
        if (raw instanceof String s) {
            return LocalDate.parse(s.trim());
        }
        throw new FilterEvaluationException("RULE_FILTER_EVAL_TYPE_MISMATCH",
                "DATE 字段值须为 LocalDate/java.sql.Date/yyyy-MM-dd 字符串：" + raw.getClass().getName());
    }

    private static Boolean toBoolean(Object raw, String fieldName) {
        if (raw instanceof Boolean b) {
            return b;
        }
        if (raw instanceof String s) {
            return parseBooleanText(s.trim(), fieldName);
        }
        throw new FilterEvaluationException("RULE_FILTER_EVAL_TYPE_MISMATCH",
                "BOOLEAN 字段值须为 Boolean/true/false 字符串：" + fieldName + " = " + raw.getClass().getName());
    }

    /**
     * {@code %} 通配匹配：{@code %} 匹配任意长度（含零）子串，其余字符按字面匹配。
     */
    private static boolean likeMatch(String pattern, String value) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char ch = pattern.charAt(i);
            if (ch == '%') {
                regex.append(".*");
            } else {
                regex.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        return value.matches(regex.toString());
    }
}
