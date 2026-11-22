package com.fmp.accounting.accounting.domain;

import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterGroup;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 冻结条件组树（dependency_json.filterGroup 嵌套 Map）→ FilterEvaluator 求值入参的平铺转换。
 *
 * <p>树节点（01BE 冻结打包）形如 { code, name, logic, conditions[{fieldName, operator, value,
 * displayOrder}], subGroups[] }，无持久化 id——转换时按深度优先顺序合成；求值仅需
 * id/parentGroupId/logic + groupId/fieldName/operator/value/displayOrder，其余 record 组件填 null。
 */
public final class FilterTreeFlattener {

    private FilterTreeFlattener() {
    }

    /**
     * 平铺结果：root + 全部组（含 root）+ 全部条件叶子。
     */
    public record FlatTree(FilterGroup root, List<FilterGroup> groups, List<FilterCondition> conditions) {
    }

    /**
     * 转换冻结条件组树；树为 null（模式二/无条件）返回 null。
     */
    public static FlatTree flatten(Map<String, Object> tree) {
        if (tree == null) {
            return null;
        }
        List<FilterGroup> groups = new ArrayList<>();
        List<FilterCondition> conditions = new ArrayList<>();
        long[] seq = {1};
        FilterGroup root = walk(tree, null, groups, conditions, seq);
        return new FlatTree(root, groups, conditions);
    }

    @SuppressWarnings("unchecked")
    private static FilterGroup walk(Map<String, Object> node, Long parentGroupId,
                                    List<FilterGroup> groups, List<FilterCondition> conditions,
                                    long[] seq) {
        long id = seq[0]++;
        FilterGroup group = new FilterGroup(id, str(node.get("code")), str(node.get("name")),
                str(node.get("logic")), parentGroupId, null, null, null, null, null, null, null);
        groups.add(group);

        Object leafConditions = node.get("conditions");
        if (leafConditions instanceof List<?> leaves) {
            for (Object leaf : leaves) {
                Map<String, Object> leafMap = (Map<String, Object>) leaf;
                conditions.add(new FilterCondition(seq[0]++, id, str(leafMap.get("fieldName")),
                        str(leafMap.get("operator")), str(leafMap.get("value")),
                        integer(leafMap.get("displayOrder")), null, null, null));
            }
        }
        Object subGroups = node.get("subGroups");
        if (subGroups instanceof List<?> children) {
            for (Object child : children) {
                walk((Map<String, Object>) child, id, groups, conditions, seq);
            }
        }
        return group;
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static Integer integer(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }
}
