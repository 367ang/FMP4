package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.domain.EventSource;
import com.fmp.accounting.rule.domain.SqlGuard;
import com.fmp.accounting.rule.domain.SqlGuardException;
import com.fmp.accounting.rule.infra.TargetViewWhitelistMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 事件来源受限 SQL 执行与运行期校验服务（P4-01BE：安全框架 8 项之运行期防线，概要设计 §5.4）。
 *
 * <p>与静态层 {@link SqlGuard} 的分工：静态校验（单条 SELECT/注释/函数白名单/绑定变量）
 * 在保存时完成；本服务承担运行期防线——
 * <ol>
 *   <li>表白名单（库内 {@code v_tgt_*} 视图清单，与只读账号授权范围一致，§5.4-2）；</li>
 *   <li>执行一律走独立只读数据源 + {@code SET TRANSACTION READ ONLY} 只读事务（§5.4-4）；</li>
 *   <li>语句超时（{@code setQueryTimeout}）与最大返回行数（包裹 LIMIT + {@code setMaxRows}）；</li>
 *   <li>外部参数仅 JDBC {@code ?} 绑定变量（禁拼接条件文本，§5.4-3）；</li>
 *   <li>保存前 {@code EXPLAIN}（FORMAT JSON）代价上限校验（扫描限制）；</li>
 *   <li>模式二冻结前校验：结果集必须携带基准表主键 {@code target_id}（列元数据），
 *       且与基准表行 1:1 不扇出（GROUP BY 主键 HAVING COUNT(*) &gt; 1 探测，§5.4 模式二）。</li>
 * </ol>
 *
 * <p>包裹执行文本形如 {@code SELECT * FROM (受限SQL) fmp_sub LIMIT n}：受限 SQL 全文静态保存
 * 且已过 SqlGuard 校验（无分号/注释/外部文本），包裹文本不含任何外部输入——不构成拼接注入面
 * （禁拼接 ORDER BY/表名/条件文本约束的是运行期外部输入，§5.4-3）。
 */
@Service
public class EventSourceSqlService {

    /** 受限 SQL 语句超时（秒） */
    public static final int QUERY_TIMEOUT_SECONDS = 10;

    /** 受限 SQL 语句超时缺省秒数（application.yml 属性缺省值同源） */
    public static final int DEFAULT_QUERY_TIMEOUT_SECONDS = 10;

    /** 样本预览最大返回行数（返回行数上限） */
    public static final int MAX_PREVIEW_ROWS = 200;

    /** EXPLAIN 估算总代价上限（扫描限制：超限冻结校验拒绝） */
    public static final double MAX_PLAN_TOTAL_COST = 1_000_000.0;

    /** EXPLAIN 估算返回行数上限 */
    public static final long MAX_PLAN_ROWS = 1_000_000L;

    /** 基准表主键列名（v_tgt_* 视图统一暴露 target_id = target_record.id，V14/V18） */
    public static final String BASE_PK_COLUMN = "target_id";

    /** EXPLAIN 输出解析（只读元数据，不涉及账务计算） */
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final DataSource eventSourceDataSource;
    private final TargetViewWhitelistMapper targetViewWhitelistMapper;

    /** 受限 SQL 语句超时（秒；{@code fmp.event-source.sql.timeout-seconds}，默认 10） */
    private final int queryTimeoutSeconds;

    public EventSourceSqlService(@Qualifier("eventSourceDataSource") DataSource eventSourceDataSource,
                                 TargetViewWhitelistMapper targetViewWhitelistMapper,
                                 @Value("${fmp.event-source.sql.timeout-seconds:10}") int queryTimeoutSeconds) {
        this.eventSourceDataSource = eventSourceDataSource;
        this.targetViewWhitelistMapper = targetViewWhitelistMapper;
        this.queryTimeoutSeconds = queryTimeoutSeconds;
    }

    /**
     * 受限查询结果：列名 + 行数据（值统一字符串化，金额保持十进制文本、日期 yyyy-MM-dd，
     * 红线第 1 条；truncated 表示返回行数达到上限可能截断）。
     */
    public record RestrictedResult(List<String> columns, List<List<String>> rows, boolean truncated) {
    }

    /**
     * EXPLAIN 估算结果（顶层 Plan）。
     */
    public record PlanEstimate(double totalCost, long planRows) {
    }

    /**
     * 目标层逻辑视图白名单（库内 {@code v_tgt_*} 视图名，与只读账号授权一致；低频调用直查元数据）。
     */
    public Set<String> targetViews() {
        return new LinkedHashSet<>(targetViewWhitelistMapper.selectTargetViews());
    }

    /**
     * 受限只读查询（模式二样本预览与后续执行批选数的统一执行通道）：
     * 只读事务 + 语句超时 + 返回行数上限 + 绑定变量，异常统一 422（预览失败可展示完整原因）。
     *
     * @param sql     已过 SqlGuard 静态校验的受限 SQL
     * @param params  绑定变量值（按占位符顺序；空值允许）
     * @param maxRows 返回行数上限（包裹 LIMIT 执行）
     */
    public RestrictedResult query(String sql, List<Object> params, int maxRows) {
        String wrapped = "SELECT * FROM (" + sql.trim() + ") fmp_sub LIMIT " + maxRows;
        List<String> columns = new ArrayList<>();
        List<List<String>> rows = new ArrayList<>();
        int returned;
        try (Connection connection = eventSourceDataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                applyReadOnly(connection);
                try (PreparedStatement statement = connection.prepareStatement(wrapped)) {
                    statement.setQueryTimeout(queryTimeoutSeconds);
                    statement.setMaxRows(maxRows);
                    List<Object> bound = params == null ? List.of() : params;
                    for (int i = 0; i < bound.size(); i++) {
                        statement.setObject(i + 1, bound.get(i));
                    }
                    try (ResultSet resultSet = statement.executeQuery()) {
                        ResultSetMetaData metaData = resultSet.getMetaData();
                        for (int c = 1; c <= metaData.getColumnCount(); c++) {
                            columns.add(metaData.getColumnLabel(c));
                        }
                        while (resultSet.next()) {
                            List<String> row = new ArrayList<>(columns.size());
                            for (int c = 1; c <= columns.size(); c++) {
                                row.add(textValue(resultSet.getObject(c)));
                            }
                            rows.add(row);
                        }
                    }
                }
            } finally {
                // 只读事务无写事实，回滚结束（样本预览不产生任何持久化状态）
                connection.rollback();
            }
            returned = rows.size();
        } catch (SQLException e) {
            throw BizException.unprocessable("RULE_EVENT_SOURCE_SQL_EXEC_FAILED",
                    "受限 SQL 执行失败：" + rootMessage(e), null);
        }
        return new RestrictedResult(columns, rows, returned >= maxRows);
    }

    /**
     * EXPLAIN 估算（只读事务）：供保存/冻结前校验「最大扫描限制」（§5.4-4）。
     * 超出代价/行数上限抛 422（预览执行失败同样 422）。
     *
     * <p>占位符以 NULL 替换后规划：EXPLAIN 只做查询规划不执行，代价估算与参数值无关；
     * {@code ?} 是绑定变量占位符且 SQL 已过 SqlGuard 校验，替换文本安全，并规避
     * PostgreSQL 对未绑定参数的类型推断失败。
     */
    public PlanEstimate explain(String sql) {
        String explain = "EXPLAIN (FORMAT JSON) " + sql.trim().replace("?", "NULL");
        String json;
        try (Connection connection = eventSourceDataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                applyReadOnly(connection);
                try (Statement statement = connection.createStatement()) {
                    statement.setQueryTimeout(queryTimeoutSeconds);
                    try (ResultSet resultSet = statement.executeQuery(explain)) {
                        resultSet.next();
                        json = resultSet.getString(1);
                    }
                }
            } finally {
                connection.rollback();
            }
        } catch (SQLException e) {
            throw BizException.unprocessable("RULE_EVENT_SOURCE_SQL_EXPLAIN_FAILED",
                    "受限 SQL EXPLAIN 失败：" + rootMessage(e), null);
        }
        try {
            JsonNode plan = objectMapper.readTree(json).get(0).get("Plan");
            double totalCost = plan.get("Total Cost").asDouble();
            long planRows = plan.get("Plan Rows").asLong();
            if (totalCost > MAX_PLAN_TOTAL_COST || planRows > MAX_PLAN_ROWS) {
                throw BizException.unprocessable("RULE_EVENT_SOURCE_SQL_SCAN_LIMIT",
                        "受限 SQL 估算扫描代价超出上限（totalCost=" + totalCost + ", rows=" + planRows
                                + "，上限 " + MAX_PLAN_TOTAL_COST + "/" + MAX_PLAN_ROWS + "）", null);
            }
            return new PlanEstimate(totalCost, planRows);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.unprocessable("RULE_EVENT_SOURCE_SQL_EXPLAIN_FAILED",
                    "受限 SQL EXPLAIN 结果解析失败", null);
        }
    }

    /**
     * 模式二冻结前运行期校验（收集式，与 {@code ConfigValidateService} 同风格）：
     * 静态语法/表白名单/基准视图锚定 → EXPLAIN 代价 → 主键列存在 → 扇出探测。
     * 返回错误明细（空 = 通过）；静态错误出现即返回（后续检查依赖前序通过）。
     *
     * <p>执行一律使用占位符替换为 NULL 的规划文本（与 {@link #explain(String)} 同策略）：
     * 校验结构与代价与绑定变量值无关，避免空参数集合与占位符数量不匹配的执行失败。
     *
     * @param source 事件来源（SQL_VIEW 模式）
     */
    public List<String> validateSqlView(EventSource source) {
        List<String> errors = new ArrayList<>();
        String sql = nullFreeSql(source.customSql());
        // 1) 静态语法 + 2) 表白名单（白名单外表引用即拒绝，越权读在应用层拦截）
        try {
            SqlGuard.validateSyntax(sql);
        } catch (SqlGuardException e) {
            errors.add(e.getMessage());
            return errors;
        }
        try {
            SqlGuard.validateTables(sql, targetViews());
        } catch (SqlGuardException e) {
            errors.add(e.getMessage());
            return errors;
        }
        // 3) 基准视图锚定：以基准表为基准，账务回写回基准目标表——基准视图必须在引用中
        Set<String> tables = new HashSet<>();
        for (String table : SqlGuard.extractTables(sql)) {
            tables.add(table.toLowerCase(Locale.ROOT));
        }
        if (!tables.contains(source.baseView().toLowerCase(Locale.ROOT))) {
            errors.add("受限 SQL 必须包含基准视图 " + source.baseView());
            return errors;
        }
        // 4) EXPLAIN 代价上限（内部抛 422）
        try {
            explain(sql);
        } catch (BizException e) {
            errors.add(e.getMessage());
            return errors;
        }
        // 5) 主键列存在（结果集元数据，只读事务）
        try {
            if (!query(sql, List.of(), 1).columns().stream()
                    .anyMatch(c -> c.equalsIgnoreCase(BASE_PK_COLUMN))) {
                errors.add("受限 SQL 结果集必须携带基准表主键列 " + BASE_PK_COLUMN);
                return errors;
            }
        } catch (BizException e) {
            errors.add(e.getMessage());
            return errors;
        }
        // 6) 扇出探测：视图行与基准表行 1:1（关联不得扇出，§5.4 模式二）——
        //    任一主键对应多行即拒绝；LIMIT 1 提前终止首个扇出，无扇出时全表聚合（冻结前低频管理操作）
        try {
            String fanout = "SELECT " + BASE_PK_COLUMN + " FROM (" + sql.trim()
                    + ") fmp_check GROUP BY " + BASE_PK_COLUMN + " HAVING COUNT(*) > 1 LIMIT 1";
            RestrictedResult result = query(fanout, List.of(), 1);
            if (!result.rows().isEmpty()) {
                errors.add("受限 SQL 存在关联扇出（同一基准表主键对应多行），不满足 1:1 约束");
            }
        } catch (BizException e) {
            errors.add(e.getMessage());
        }
        return errors;
    }

    // ===== 私有辅助 =====

    /**
     * 校验规划文本：{@code ?} 占位符替换为 NULL（校验结构与代价与绑定变量值无关；
     * {@code ?} 是绑定变量占位符且 SQL 已过 SqlGuard——替换文本安全）。
     */
    private static String nullFreeSql(String sql) {
        return sql.trim().replace("?", "NULL");
    }

    /**
     * 事务只读（在事务第一条语句执行 {@code SET TRANSACTION READ ONLY}）：
     * 数据库层兜底拒绝写操作（预览/校验不产生任何持久化状态，§5.4-4）。
     */
    private static void applyReadOnly(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET TRANSACTION READ ONLY");
        }
    }

    /**
     * 行值字符串化：金额等十进制保持 plainString（禁浮点尾巴，红线第 1 条）、
     * 日期时间 ISO 文本，其余 String.valueOf（null 保持 null）。
     */
    private static String textValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        return String.valueOf(value);
    }

    private static String rootMessage(SQLException e) {
        String message = e.getMessage();
        while (e.getNextException() != null) {
            e = e.getNextException();
            message = e.getMessage();
        }
        return message == null ? e.getClass().getSimpleName() : message;
    }
}
