package com.fmp.accounting.shared.api;

import java.util.List;

/**
 * 列表排序契约（ADR-0010）：{@code sortField} 逐端点 enum 白名单 + {@code sortOrder}（asc|desc）。
 *
 * <p>通用校验机制（第二个使用方出现后自 masterdata 泛化提升，仓库规则：通用机制进 shared）：
 * API 层校验非法 400 统一错误体；MyBatis 侧以 {@code <choose>} 将白名单值映射到固定列名
 * （红线 9：禁止拼接 ORDER BY）。各端点白名单常量与错误码前缀留在各自模块
 * （Controller 内常量与 {@code @Schema(allowableValues)}、mapper {@code <choose>} 三者保持一致，
 * 由端点契约测试兜底）。
 */
public final class ListSortSupport {

    /** 归一化后的排序参数：sortField 为白名单值、sortOrder 为 asc/desc；两者皆 null 表示端点默认序 */
    public record Sort(String sortField, String sortOrder) {
    }

    private ListSortSupport() {
    }

    /**
     * 校验并归一化排序参数：全空 = 端点默认序；只传 sortField 默认升序；
     * 仅传 sortOrder（sortField 缺失）或 sortField 不在白名单 → 400 {@code fieldInvalidCode}；
     * sortOrder 非 asc/desc → 400 {@code orderInvalidCode}。
     *
     * <p>错误码按各模块前缀约定传入（如 masterdata 的 {@code MD_SORT_FIELD_INVALID}）。
     */
    public static Sort requireSort(String sortField, String sortOrder, List<String> whitelist,
                                   String fieldInvalidCode, String orderInvalidCode) {
        if (sortField == null || sortField.isBlank()) {
            if (sortOrder != null && !sortOrder.isBlank()) {
                throw BizException.badRequest(fieldInvalidCode,
                        "仅提供 sortOrder 时必须同时提供 sortField");
            }
            return new Sort(null, null);
        }
        if (!whitelist.contains(sortField)) {
            throw BizException.badRequest(fieldInvalidCode,
                    "sortField 不在排序白名单内：" + sortField + "（可选 " + String.join("/", whitelist) + "）");
        }
        if (sortOrder == null || sortOrder.isBlank()) {
            return new Sort(sortField, "asc");
        }
        if (!"asc".equals(sortOrder) && !"desc".equals(sortOrder)) {
            throw BizException.badRequest(orderInvalidCode,
                    "sortOrder 取值非法：" + sortOrder + "（可选 asc/desc）");
        }
        return new Sort(sortField, sortOrder);
    }
}
