package com.fmp.accounting.rule.domain;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 受限 SQL 静态校验器单元测试（P4-01BE：安全框架 8 项之解析器项，概要设计 §5.4）。
 *
 * <p>覆盖包 01 DoD 测试项的静态部分：注入、非白名单表、危险函数与多语句拒绝、
 * 注释夹带拒绝；运行期部分（超时/越权/扇出/主键）见 EventSourceSqlIT（真实 PostgreSQL）。
 */
class SqlGuardTest {

    private static final Set<String> VIEWS = Set.of("v_tgt_pay_order", "v_tgt_pay_order_cancel");

    // ===== 合法通过 =====

    @Test
    void 合法单条SELECT通过() {
        assertThatCode(() -> SqlGuard.validateSyntax(
                "SELECT t.target_id, t.biz_no, t.amount FROM v_tgt_pay_order t WHERE t.amount > ?"))
                .doesNotThrowAnyException();
        assertThatCode(() -> SqlGuard.validateTables(
                "SELECT t.target_id, t.biz_no, t.amount FROM v_tgt_pay_order t WHERE t.amount > ?", VIEWS))
                .doesNotThrowAnyException();
    }

    @Test
    void UNION与JOIN与白名单函数通过() {
        assertThatCode(() -> SqlGuard.validateSyntax(
                "SELECT a.biz_no, COALESCE(a.amount, 0) FROM v_tgt_pay_order a "
                        + "JOIN v_tgt_pay_order_cancel c ON a.biz_no = c.order_no "
                        + "UNION SELECT b.biz_no, ABS(b.amount) FROM v_tgt_pay_order b "
                        + "ORDER BY 1"))
                .doesNotThrowAnyException();
    }

    @Test
    void 子查询IN与EXISTS通过() {
        assertThatCode(() -> SqlGuard.validateSyntax(
                "SELECT t.biz_no FROM v_tgt_pay_order t WHERE EXISTS ("
                        + "SELECT 1 FROM v_tgt_pay_order_cancel c WHERE c.order_no = t.biz_no)"))
                .doesNotThrowAnyException();
    }

    // ===== 多语句 / DDL / DML / 注释 =====

    @Test
    void 多语句分号拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "SELECT * FROM v_tgt_pay_order; DROP TABLE v_tgt_pay_order"))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("多语句");
    }

    @Test
    void 行注释拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "SELECT * FROM v_tgt_pay_order -- DROP TABLE x"))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("注释");
    }

    @Test
    void 块注释拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "SELECT * /* 注释夹带 */ FROM v_tgt_pay_order"))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("注释");
    }

    @Test
    void DDL与DML拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateSyntax("DROP TABLE v_tgt_pay_order"))
                .isInstanceOf(SqlGuardException.class);
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "DELETE FROM v_tgt_pay_order WHERE target_id = 1"))
                .isInstanceOf(SqlGuardException.class);
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "UPDATE v_tgt_pay_order SET amount = 0"))
                .isInstanceOf(SqlGuardException.class);
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "INSERT INTO v_tgt_pay_order (biz_no) VALUES ('x')"))
                .isInstanceOf(SqlGuardException.class);
    }

    @Test
    void CTE与LATERAL拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "WITH t AS (SELECT * FROM v_tgt_pay_order) SELECT * FROM t"))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("WITH");
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "SELECT * FROM v_tgt_pay_order t, LATERAL (SELECT 1) lat"))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("LATERAL");
    }

    // ===== 表白名单 =====

    @Test
    void 白名单外表拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateTables(
                "SELECT * FROM target_record", VIEWS))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("v_tgt_");
        // 库内不存在的前缀视图（元数据白名单双重校验）
        assertThatThrownBy(() -> SqlGuard.validateTables(
                "SELECT * FROM v_tgt_not_registered", VIEWS))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("白名单");
    }

    @Test
    void 子查询越权表拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateTables(
                "SELECT * FROM v_tgt_pay_order t WHERE t.biz_no IN (SELECT biz_no FROM target_record)", VIEWS))
                .isInstanceOf(SqlGuardException.class);
    }

    @Test
    void 无表引用拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateTables("SELECT 1", VIEWS))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("v_tgt_");
    }

    // ===== 函数白名单与确定性 =====

    @Test
    void 危险函数pg_sleep拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "SELECT * FROM v_tgt_pay_order WHERE (SELECT pg_sleep(10)) IS NOT NULL"))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("函数");
    }

    @Test
    void 随机函数拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "SELECT random() FROM v_tgt_pay_order"))
                .isInstanceOf(SqlGuardException.class);
    }

    @Test
    void 当前时间关键字与now拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "SELECT * FROM v_tgt_pay_order WHERE accounting_date = CURRENT_DATE"))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("当前时间");
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "SELECT now() FROM v_tgt_pay_order"))
                .isInstanceOf(SqlGuardException.class);
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "SELECT CURRENT_TIMESTAMP FROM v_tgt_pay_order"))
                .isInstanceOf(SqlGuardException.class);
    }

    @Test
    void 序列取值拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateSyntax(
                "SELECT nextval('seq') FROM v_tgt_pay_order"))
                .isInstanceOf(SqlGuardException.class);
    }

    // ===== 绑定变量 =====

    @Test
    void 占位符数量上限拒绝() {
        StringBuilder sql = new StringBuilder("SELECT * FROM v_tgt_pay_order WHERE ");
        for (int i = 0; i <= SqlGuard.MAX_JDBC_PARAMETERS; i++) {
            if (i > 0) {
                sql.append(" OR ");
            }
            sql.append("biz_no = ?");
        }
        assertThatThrownBy(() -> SqlGuard.validateSyntax(sql.toString()))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("绑定变量");
    }

    // ===== 输入兜底 =====

    @Test
    void 空SQL与超长SQL拒绝() {
        assertThatThrownBy(() -> SqlGuard.validateSyntax("  "))
                .isInstanceOf(SqlGuardException.class);
        assertThatThrownBy(() -> SqlGuard.validateSyntax("SELECT '" + "x".repeat(SqlGuard.MAX_SQL_LENGTH) + "' FROM v_tgt_pay_order"))
                .isInstanceOf(SqlGuardException.class)
                .hasMessageContaining("长度");
        assertThatThrownBy(() -> SqlGuard.validateTables("SELECT 1", Set.of()))
                .isInstanceOf(SqlGuardException.class);
    }
}
