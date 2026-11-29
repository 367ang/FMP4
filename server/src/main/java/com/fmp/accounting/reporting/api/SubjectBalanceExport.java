package com.fmp.accounting.reporting.api;

import java.util.List;

/**
 * 科目余额表导出数据（工单 04，仅服务层内部传输，不经 HTTP 暴露）：
 * 全部行（与分页同一查询口径、已按科目编码与期间排序）+ 解析后的期间起止
 * （日维度 yyyy-MM-dd、月维度 yyyy-MM，含缺省默认值），供导出文件名携带报表期间。
 */
public record SubjectBalanceExport(List<SubjectBalanceRow> rows, String periodFrom, String periodTo) {
}
