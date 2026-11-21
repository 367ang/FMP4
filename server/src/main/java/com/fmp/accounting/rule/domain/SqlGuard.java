package com.fmp.accounting.rule.domain;

import net.sf.jsqlparser.expression.BinaryExpression;
import net.sf.jsqlparser.expression.CaseExpression;
import net.sf.jsqlparser.expression.CastExpression;
import net.sf.jsqlparser.expression.DateTimeLiteralExpression;
import net.sf.jsqlparser.expression.DateValue;
import net.sf.jsqlparser.expression.DoubleValue;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitor;
import net.sf.jsqlparser.expression.ExtractExpression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.HexValue;
import net.sf.jsqlparser.expression.IntervalExpression;
import net.sf.jsqlparser.expression.JdbcParameter;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.NotExpression;
import net.sf.jsqlparser.expression.NullValue;
import net.sf.jsqlparser.expression.NumericBind;
import net.sf.jsqlparser.expression.Parenthesis;
import net.sf.jsqlparser.expression.SignedExpression;
import net.sf.jsqlparser.expression.StringValue;
import net.sf.jsqlparser.expression.TimeKeyExpression;
import net.sf.jsqlparser.expression.TimeValue;
import net.sf.jsqlparser.expression.TimestampValue;
import net.sf.jsqlparser.expression.TrimFunction;
import net.sf.jsqlparser.expression.NextValExpression;
import net.sf.jsqlparser.expression.WhenClause;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.AllTableColumns;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.LateralSubSelect;
import net.sf.jsqlparser.statement.select.OrderByElement;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.util.TablesNamesFinder;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 事件来源受限 SQL 静态校验器（P4-01BE：安全框架 8 项之解析器项，概要设计 §5.4）。
 *
 * <p>职责（默认拒绝语义，仅放行明确允许的结构）：
 * <ol>
 *   <li>单条 {@code SELECT}：拒绝多语句（分号）、DDL/DML（解析结果非 Select）、
 *       WITH（CTE 扩大校验面）与 LATERAL 子查询；</li>
 *   <li>拒绝注释夹带：{@code --} 与 {@code /*&#42;/} 一律拒绝（静态 SQL 无需注释）；</li>
 *   <li>表白名单：全部表引用（含子查询）必须是目标层 {@code v_tgt_*} 逻辑视图；</li>
 *   <li>函数白名单：默认禁止函数调用，仅放行确定性纯函数白名单——阻断 {@code pg_sleep}
 *       等危险调用；{@code CURRENT_DATE}/{@code now()} 等当前时间取值同样拒绝
 *       （账务红线第 8 条确定性，日期由批次显式传入）；</li>
 *   <li>绑定变量：外部参数仅允许 JDBC {@code ?} 占位符（由执行方绑定），数量有上限。</li>
 * </ol>
 *
 * <p>表达式树遍历为显式递归（{@link ExpressionGuard} 实现 {@link ExpressionVisitor}）：
 * 已知安全结构（算术/比较/逻辑、IN/EXISTS/BETWEEN/LIKE/IS NULL、CASE、CAST、函数参数、
 * 子查询）逐层展开；未知或专有结构（窗口函数、JSON 表达式、数组、变量赋值等）一律拒绝——
 * 不依赖解析器默认遍历的完备性（其 IN/IS NULL 分支不递归子表达式，显式展开才可审计）。
 *
 * <p>不承担：语句超时、扫描/返回行数上限、只读事务、EXPLAIN 与样本预览（运行期防线，
 * 归 {@code EventSourceSqlService}）；禁拼接 ORDER BY/表名/条件文本是执行方约束
 * （SQL 全文静态保存，包裹执行文本不引入外部输入）。
 *
 * <p>校验不通过抛 {@link SqlGuardException}（message 中文可直接展示），service 层转 422。
 */
public final class SqlGuard {

    /** 目标层逻辑视图统一前缀（表白名单，概要设计 §5.4-2 / §7.4） */
    public static final String TARGET_VIEW_PREFIX = "v_tgt_";

    /** SQL 文本长度上限（防超长语句拖垮解析与执行） */
    public static final int MAX_SQL_LENGTH = 8000;

    /** JDBC 占位符数量上限（外部参数仅绑定变量，§5.4-3） */
    public static final int MAX_JDBC_PARAMETERS = 10;

    /**
     * 放行的确定性纯函数白名单（小写；默认拒绝语义——不在此列一律拒绝）。
     * 不含任何读取当前时间/随机数/环境信息的函数（账务红线第 8 条确定性）：
     * {@code now/random/pg_sleep/version/current_user} 等均被拒绝。
     */
    private static final Set<String> ALLOWED_FUNCTIONS = Set.of(
            // 数值
            "abs", "ceil", "ceiling", "floor", "round", "trunc", "mod", "sign", "sqrt", "power", "exp", "ln", "log",
            // 比较/取值
            "greatest", "least", "coalesce", "nullif",
            // 字符串
            "upper", "lower", "initcap", "length", "char_length", "character_length", "octet_length",
            "bit_length", "substring", "substr", "trim", "btrim", "ltrim", "rtrim", "lpad", "rpad",
            "left", "right", "position", "strpos", "replace", "translate", "reverse", "repeat",
            "concat", "concat_ws", "split_part", "regexp_replace",
            // 日期（输入驱动，非读取当前时间）
            "to_char", "to_number", "to_date", "date_trunc", "date_part", "extract", "age");

    private SqlGuard() {
    }

    /**
     * 语法层校验（§5.4-1/3/4 的静态部分）：单条 SELECT、无注释、无分号、CTE/LATERAL 拒绝、
     * 函数白名单、占位符上限。表白名单归 {@link #validateTables}（service 层按库内视图清单调用）。
     *
     * @param sql 受限 SQL 全文（静态保存文本）
     * @throws SqlGuardException 校验不通过（message 中文可直接展示）
     */
    public static void validateSyntax(String sql) {
        if (sql == null || sql.isBlank()) {
            throw new SqlGuardException("受限 SQL 不能为空");
        }
        String trimmed = sql.trim();
        if (trimmed.length() > MAX_SQL_LENGTH) {
            throw new SqlGuardException("受限 SQL 长度不得超过 " + MAX_SQL_LENGTH + " 字符");
        }
        // 多语句与注释夹带：文本预检拒绝（解析器会忽略注释，不能依赖其报错）
        if (trimmed.indexOf(';') >= 0) {
            throw new SqlGuardException("受限 SQL 不允许多语句（检测到分号）");
        }
        if (trimmed.contains("--") || trimmed.contains("/*") || trimmed.contains("*/")) {
            throw new SqlGuardException("受限 SQL 不允许注释（-- 或 /* */）");
        }
        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(trimmed);
        } catch (Exception e) {
            throw new SqlGuardException("受限 SQL 解析失败：仅允许单条标准 SELECT 语句");
        }
        if (!(statement instanceof Select select)) {
            throw new SqlGuardException("受限 SQL 仅允许 SELECT 语句（拒绝 DDL/DML）");
        }
        int[] parameterCount = {0};
        checkSelect(select, new ExpressionGuard(parameterCount), true);
        if (parameterCount[0] > MAX_JDBC_PARAMETERS) {
            throw new SqlGuardException("受限 SQL 绑定变量（?）数量不得超过 " + MAX_JDBC_PARAMETERS);
        }
    }

    /**
     * 表白名单校验（§5.4-2）：全部表引用（含子查询）必须是 {@code v_tgt_} 前缀逻辑视图，
     * 且都在传入的库内视图清单内（运行时只读账号仅对这些视图有 SELECT 权限）。
     *
     * @param sql          受限 SQL 全文
     * @param allowedViews 库内 v_tgt_* 视图名清单（service 层经元数据查询获得）
     * @throws SqlGuardException 存在白名单外表引用
     */
    public static void validateTables(String sql, Set<String> allowedViews) {
        Set<String> tables = extractTables(sql);
        if (tables.isEmpty()) {
            throw new SqlGuardException("受限 SQL 必须引用目标层 v_tgt_* 逻辑视图");
        }
        for (String table : tables) {
            if (!table.toLowerCase(Locale.ROOT).startsWith(TARGET_VIEW_PREFIX)) {
                throw new SqlGuardException("受限 SQL 只允许引用目标层 v_tgt_* 逻辑视图：" + table);
            }
            if (allowedViews.stream().noneMatch(v -> v.equalsIgnoreCase(table))) {
                throw new SqlGuardException("受限 SQL 引用了白名单之外的表或视图：" + table);
            }
        }
    }

    /**
     * 提取全部表引用（含子查询，去重保序）；解析失败按语法错误处理。
     */
    public static Set<String> extractTables(String sql) {
        try {
            Statement statement = CCJSqlParserUtil.parse(sql.trim());
            TablesNamesFinder finder = new TablesNamesFinder();
            return new LinkedHashSet<>(finder.getTableList(statement));
        } catch (SqlGuardException e) {
            throw e;
        } catch (Exception e) {
            throw new SqlGuardException("受限 SQL 解析失败：仅允许单条标准 SELECT 语句");
        }
    }

    // ===== 语法树遍历 =====

    /** 校验一个 Select 节点（含括号包装与集合查询），并统一拒绝 WITH 子句；topLevel 区分顶层（必须 FROM）与子查询（SELECT 常量合法） */
    private static void checkSelect(Select select, ExpressionGuard guard, boolean topLevel) {
        if (select.getWithItemsList() != null && !select.getWithItemsList().isEmpty()) {
            throw new SqlGuardException("受限 SQL 不允许 WITH（CTE）子句");
        }
        if (select instanceof PlainSelect plain) {
            checkPlainSelect(plain, guard, topLevel);
        } else if (select instanceof SetOperationList list) {
            for (Select part : list.getSelects()) {
                checkSelect(part, guard, topLevel);
            }
        } else if (select instanceof ParenthesedSelect parenthesed) {
            checkSelect(parenthesed.getSelect(), guard, topLevel);
        } else {
            throw new SqlGuardException("受限 SQL 仅允许普通查询或集合查询（UNION 等），当前结构不支持");
        }
    }

    /** 校验单个 PlainSelect：LATERAL 拒绝 + 全部表达式走表达式守卫 */
    private static void checkPlainSelect(PlainSelect plain, ExpressionGuard guard, boolean topLevel) {
        checkFromItem(plain.getFromItem(), guard, topLevel);
        if (plain.getJoins() != null) {
            for (Join join : plain.getJoins()) {
                checkFromItem(join.getRightItem(), guard, true);
                checkExpression(join.getOnExpression(), guard);
            }
        }
        if (plain.getSelectItems() != null) {
            for (SelectItem<?> item : plain.getSelectItems()) {
                checkExpression(item.getExpression(), guard);
            }
        }
        checkExpression(plain.getWhere(), guard);
        checkExpression(plain.getHaving(), guard);
        checkOrderBy(plain.getOrderByElements(), guard);
    }

    private static void checkFromItem(FromItem fromItem, ExpressionGuard guard, boolean topLevel) {
        if (fromItem == null) {
            // 顶层必须有 FROM；子查询 SELECT 常量（无 FROM）合法
            if (topLevel) {
                throw new SqlGuardException("受限 SQL 缺少 FROM 子句");
            }
            return;
        }
        // LATERAL 子查询不在 TablesNamesFinder 的可靠覆盖内，明确拒绝
        if (fromItem instanceof LateralSubSelect) {
            throw new SqlGuardException("受限 SQL 不允许 LATERAL 子查询");
        }
        if (fromItem instanceof Select subQuery) {
            checkSelect(subQuery, guard, false);
        }
    }

    private static void checkOrderBy(List<OrderByElement> orderByElements, ExpressionGuard guard) {
        if (orderByElements == null) {
            return;
        }
        for (OrderByElement element : orderByElements) {
            checkExpression(element.getExpression(), guard);
        }
    }

    private static void checkExpression(Expression expression, ExpressionGuard guard) {
        if (expression != null) {
            expression.accept(guard);
        }
    }

    private static void checkExpressions(List<? extends Expression> expressions, ExpressionGuard guard) {
        if (expressions != null) {
            for (Expression expression : expressions) {
                checkExpression(expression, guard);
            }
        }
    }

    /**
     * 表达式守卫：显式递归遍历 + 默认拒绝未知结构（函数白名单/占位符计数/当前时间拒绝/
     * 子查询进入）。组合表达式仅放行标准 SQL 结构；窗口函数、JSON、数组、变量赋值等
     * 专有语法不在事件来源受限 SQL 的允许范围内。
     */
    private static final class ExpressionGuard implements ExpressionVisitor {

        private final int[] parameterCount;

        private ExpressionGuard(int[] parameterCount) {
            this.parameterCount = parameterCount;
        }

        /** 未知/专有表达式结构默认拒绝（默认拒绝语义的兜底分支） */
        private static SqlGuardException unsupported(Class<?> type) {
            return new SqlGuardException("受限 SQL 不允许的表达式结构：" + type.getSimpleName());
        }

        // ===== 终点（无子表达式，放行） =====

        @Override
        public void visit(Column column) {
            // 列引用：终点（列名合法性由视图字段与表白名单承载）
        }

        @Override
        public void visit(LongValue value) {
        }

        @Override
        public void visit(DoubleValue value) {
        }

        @Override
        public void visit(StringValue value) {
        }

        @Override
        public void visit(DateValue value) {
        }

        @Override
        public void visit(TimeValue value) {
        }

        @Override
        public void visit(TimestampValue value) {
        }

        @Override
        public void visit(HexValue value) {
        }

        @Override
        public void visit(NullValue value) {
        }

        @Override
        public void visit(NumericBind bind) {
        }

        @Override
        public void visit(DateTimeLiteralExpression literal) {
        }

        @Override
        public void visit(IntervalExpression interval) {
            // INTERVAL '1 day' 字面量：放行
        }

        @Override
        public void visit(AllColumns allColumns) {
        }

        @Override
        public void visit(AllTableColumns allTableColumns) {
        }

        // ===== 绑定变量 =====

        @Override
        public void visit(JdbcParameter parameter) {
            parameterCount[0]++;
        }

        // ===== 组合结构（显式递归） =====

        @Override
        public void visit(Parenthesis parenthesis) {
            checkExpression(parenthesis.getExpression(), this);
        }

        @Override
        public void visit(NotExpression not) {
            checkExpression(not.getExpression(), this);
        }

        @Override
        public void visit(SignedExpression signed) {
            checkExpression(signed.getExpression(), this);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.IsNullExpression isNull) {
            checkExpression(isNull.getLeftExpression(), this);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.Between between) {
            checkExpression(between.getLeftExpression(), this);
            checkExpression(between.getBetweenExpressionStart(), this);
            checkExpression(between.getBetweenExpressionEnd(), this);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.InExpression in) {
            checkExpression(in.getLeftExpression(), this);
            // 右侧统一为 Expression：值列表走 ExpressionList 遍历、子查询走 ParenthesedSelect 进入
            checkExpression(in.getRightExpression(), this);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.ExistsExpression exists) {
            checkExpression(exists.getRightExpression(), this);
        }

        @Override
        public void visit(CaseExpression caseExpression) {
            checkExpression(caseExpression.getSwitchExpression(), this);
            checkExpression(caseExpression.getElseExpression(), this);
            checkExpressions(caseExpression.getWhenClauses(), this);
        }

        @Override
        public void visit(WhenClause whenClause) {
            checkExpression(whenClause.getWhenExpression(), this);
            checkExpression(whenClause.getThenExpression(), this);
        }

        @Override
        public void visit(CastExpression cast) {
            checkExpression(cast.getLeftExpression(), this);
        }

        @Override
        public void visit(ExtractExpression extract) {
            checkExpression(extract.getExpression(), this);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.ExpressionList<?> list) {
            checkExpressions(list.getExpressions(), this);
        }

        @Override
        public void visit(Select select) {
            checkSelect(select, this, false);
        }

        @Override
        public void visit(ParenthesedSelect subQuery) {
            checkSelect(subQuery, this, false);
        }

        /** 算术/比较/逻辑二元表达式（统一递归两侧） */
        private void visitBinary(BinaryExpression binary) {
            checkExpression(binary.getLeftExpression(), this);
            checkExpression(binary.getRightExpression(), this);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.Addition expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.Subtraction expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.Multiplication expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.Division expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.Modulo expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.Concat expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.IntegerDivision expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.BitwiseAnd expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.BitwiseOr expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.BitwiseXor expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.BitwiseLeftShift expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.arithmetic.BitwiseRightShift expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.conditional.AndExpression expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.conditional.OrExpression expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.conditional.XorExpression expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.EqualsTo expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.NotEqualsTo expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.GreaterThan expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.GreaterThanEquals expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.MinorThan expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.MinorThanEquals expression) {
            visitBinary(expression);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.LikeExpression expression) {
            visitBinary(expression);
        }

        // ===== 函数白名单 =====

        @Override
        public void visit(Function function) {
            String name = function.getName() == null ? "" : function.getName().toLowerCase(Locale.ROOT);
            if (!ALLOWED_FUNCTIONS.contains(name)) {
                throw new SqlGuardException("受限 SQL 不允许调用函数（函数白名单之外）：" + function.getName());
            }
            checkExpressions(function.getParameters(), this);
        }

        @Override
        public void visit(TrimFunction trim) {
            // TRIM(x)/TRIM(BOTH x FROM y)：白名单函数，表达式递归
            checkExpression(trim.getExpression(), this);
        }

        // ===== 默认拒绝（当前时间/序列/专有结构） =====

        @Override
        public void visit(TimeKeyExpression timeKey) {
            // CURRENT_DATE/CURRENT_TIMESTAMP/LOCALTIMESTAMP 等：确定性破坏（红线第 8 条）
            throw new SqlGuardException("受限 SQL 不允许读取当前时间（"
                    + timeKey.getStringValue() + "），日期由批次显式传入");
        }

        @Override
        public void visit(NextValExpression nextVal) {
            throw new SqlGuardException("受限 SQL 不允许序列取值（NEXTVAL）");
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.JdbcNamedParameter parameter) {
            throw unsupported(parameter.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.UserVariable variable) {
            throw unsupported(variable.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.VariableAssignment assignment) {
            throw unsupported(assignment.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.AnyComparisonExpression any) {
            throw unsupported(any.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.AnalyticExpression analytic) {
            throw unsupported(analytic.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.JsonAggregateFunction function) {
            throw unsupported(function.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.JsonFunction function) {
            throw unsupported(function.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.TranscodingFunction function) {
            throw unsupported(function.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.OracleNamedFunctionParameter parameter) {
            throw unsupported(parameter.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.RowConstructor<?> row) {
            throw unsupported(row.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.RowGetExpression row) {
            throw unsupported(row.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.ArrayConstructor array) {
            throw unsupported(array.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.ArrayExpression array) {
            throw unsupported(array.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.TimezoneExpression timezone) {
            throw unsupported(timezone.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.KeepExpression keep) {
            throw unsupported(keep.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.FullTextSearch search) {
            throw unsupported(search.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.MySQLGroupConcat groupConcat) {
            throw unsupported(groupConcat.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.XMLSerializeExpr serialize) {
            throw unsupported(serialize.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.OracleHierarchicalExpression hierarchical) {
            throw unsupported(hierarchical.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.JsonExpression json) {
            throw unsupported(json.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.AllValue allValue) {
            throw unsupported(allValue.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.CollateExpression collate) {
            throw unsupported(collate.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.ConnectByRootOperator root) {
            throw unsupported(root.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.OverlapsCondition overlaps) {
            throw unsupported(overlaps.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.RangeExpression range) {
            throw unsupported(range.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.Contains expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.ContainedBy expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.Matches expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.DoubleAnd expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.GeometryDistance expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.JsonOperator expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.RegExpMatchOperator expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.SimilarToExpression expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.TSQLLeftJoin expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.TSQLRightJoin expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.IsDistinctExpression expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.IsBooleanExpression expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.MemberOfExpression expression) {
            throw unsupported(expression.getClass());
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.OracleHint hint) {
            throw unsupported(hint.getClass());
        }
    }
}
