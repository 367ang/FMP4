package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.domain.BatchParams;
import com.fmp.accounting.accounting.domain.EventSourceSnapshot;
import com.fmp.accounting.accounting.domain.FilterTreeFlattener;
import com.fmp.accounting.accounting.infra.ReleaseSnapshotMapper;
import com.fmp.accounting.accounting.infra.TargetRecordSelectionMapper;
import com.fmp.accounting.rule.domain.FilterEvaluator;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.service.EventSourceSqlService;
import com.fmp.accounting.rule.service.FilterFieldMetaReadService;
import com.fmp.accounting.shared.api.BizException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 执行批选数服务（P4-06；§6.2：NEW + 来源筛选条件 + 日期范围，keyset 排序）。
 *
 * <p>模式一（TARGET_TABLE）：冻结快照 baseView（v_tgt_* 白名单校验）分页 keyset 查行，
 * 行数据经 {@link FilterEvaluator} 内存过滤（冻结条件组树 AST，红线 4 固定版本）。
 * 模式二（SQL_VIEW）：冻结 customSql 经 {@link EventSourceSqlService#query} 只读通道执行
 * （超时/行数上限/绑定变量），结果行内存过滤 NEW + 日期范围（SQL 自包含、绑定参数为空）。
 *
 * <p>两模式均返回 target_record 主键集合（确定性升序），供逐条 CAS 抢占处理。
 */
@Service
public class EventSelectionService {

    /** 动态视图/列名安全格式（快照值双重校验之一，防注入面，红线 9） */
    private static final Pattern IDENTIFIER = Pattern.compile("^[a-z_][a-z0-9_]*$");

    /** 模式一单页行数（keyset 循环分页） */
    private static final int PAGE_SIZE = 500;

    /** 模式二选数返回行数上限（冻结时 EXPLAIN 行数上限内；批次选数上限） */
    private static final int SELECTION_MAX_ROWS = 100_000;

    private final ReleaseSnapshotMapper releaseSnapshotMapper;
    private final TargetRecordSelectionMapper selectionMapper;
    private final FilterFieldMetaReadService filterFieldMetaReadService;
    private final EventSourceSqlService eventSourceSqlService;

    public EventSelectionService(ReleaseSnapshotMapper releaseSnapshotMapper,
                                 TargetRecordSelectionMapper selectionMapper,
                                 FilterFieldMetaReadService filterFieldMetaReadService,
                                 EventSourceSqlService eventSourceSqlService) {
        this.releaseSnapshotMapper = releaseSnapshotMapper;
        this.selectionMapper = selectionMapper;
        this.filterFieldMetaReadService = filterFieldMetaReadService;
        this.eventSourceSqlService = eventSourceSqlService;
    }

    /**
     * 按批次固定快照选数（确定性 target_id 升序）。
     */
    public List<Long> select(BatchParams params) {
        // 选数筛选条件来自事件来源快照（01BE 冻结）；03BE 事件级快照内联筛选后统一
        EventSourceSnapshot snapshot = loadSnapshot(params.sourceReleaseId());
        requireIdentifier(snapshot.baseView(), "baseView");
        if (EventSourceSnapshot.MODE_TARGET_TABLE.equals(snapshot.sourceMode())) {
            return selectByTargetTable(snapshot, params);
        }
        if (EventSourceSnapshot.MODE_SQL_VIEW.equals(snapshot.sourceMode())) {
            return selectBySqlView(snapshot, params);
        }
        throw BizException.unprocessable("ACC_SELECTION_MODE_UNKNOWN",
                "事件来源模式不识别：" + snapshot.sourceMode(),
                Map.of("sourceMode", snapshot.sourceMode() == null ? "null" : snapshot.sourceMode()));
    }

    // ------------------------------------------------------------- 模式一

    private List<Long> selectByTargetTable(EventSourceSnapshot snapshot, BatchParams params) {
        var tree = FilterTreeFlattener.flatten(snapshot.filterGroupTree());
        List<FilterFieldMeta> metas = filterFieldMetaReadService.listAll();

        List<Long> selected = new ArrayList<>();
        Long lastId = null;
        while (true) {
            List<Map<String, Object>> rows = selectionMapper.selectForBatch(
                    snapshot.baseView(), params.dateFrom(), params.dateTo(), lastId, PAGE_SIZE);
            if (rows.isEmpty()) {
                break;
            }
            for (Map<String, Object> row : rows) {
                boolean matched = tree == null || FilterEvaluator.evaluate(
                        tree.root(), tree.groups(), tree.conditions(), metas, row);
                if (matched) {
                    selected.add(((Number) row.get("target_id")).longValue());
                }
            }
            Long pageLast = ((Number) rows.get(rows.size() - 1).get("target_id")).longValue();
            if (rows.size() < PAGE_SIZE || pageLast.equals(lastId)) {
                break;
            }
            lastId = pageLast;
        }
        return selected;
    }

    // ------------------------------------------------------------- 模式二

    private List<Long> selectBySqlView(EventSourceSnapshot snapshot, BatchParams params) {
        // 冻结 SQL 自包含（1:1 与主键列由冻结校验保证）；状态与日期为账务口径，结果行内存过滤
        EventSourceSqlService.RestrictedResult result =
                eventSourceSqlService.query(snapshot.customSql(), List.of(), SELECTION_MAX_ROWS);
        List<String> columns = result.columns();
        int idIndex = columns.indexOf("target_id");
        int statusIndex = columns.indexOf("accounting_status");
        int dateIndex = columns.indexOf("accounting_date");
        if (idIndex < 0) {
            throw BizException.unprocessable("ACC_SELECTION_PK_MISSING",
                    "选数结果缺少基准表主键列 target_id", Map.of("baseView", snapshot.baseView()));
        }
        List<Long> selected = new ArrayList<>();
        for (List<String> row : result.rows()) {
            if (statusIndex >= 0 && !"NEW".equals(row.get(statusIndex))) {
                continue;
            }
            if (dateIndex >= 0 && !inRange(row.get(dateIndex), params)) {
                continue;
            }
            selected.add(Long.parseLong(row.get(idIndex)));
        }
        return selected;
    }

    private boolean inRange(String dateText, BatchParams params) {
        if (dateText == null || dateText.isBlank()) {
            return false;
        }
        var date = java.time.LocalDate.parse(dateText);
        return !date.isBefore(params.dateFrom()) && !date.isAfter(params.dateTo());
    }

    // ------------------------------------------------------------- 校验与快照

    private EventSourceSnapshot loadSnapshot(Long releaseId) {
        String content = releaseSnapshotMapper.selectContentJson(releaseId);
        if (content == null || content.isBlank()) {
            throw BizException.notFound("ACC_RELEASE_NOT_FOUND", "规则发布快照不存在：" + releaseId);
        }
        String dependency = releaseSnapshotMapper.selectDependencyJson(releaseId);
        return EventSourceSnapshot.parse(content, dependency);
    }

    private void requireIdentifier(String value, String field) {
        Set<String> views = eventSourceSqlService.targetViews();
        if (value == null || !IDENTIFIER.matcher(value).matches()
                || (views != null && !views.isEmpty() && !views.contains(value))) {
            throw BizException.unprocessable("ACC_SELECTION_VIEW_REJECTED",
                    "动态标识未通过白名单/格式校验（" + field + "=" + value + "）",
                    Map.of(field, value == null ? "null" : value));
        }
    }
}
