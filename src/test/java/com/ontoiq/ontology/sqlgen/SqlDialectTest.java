package com.ontoiq.ontology.sqlgen;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("SQL 方言解耦与渲染单元测试")
class SqlDialectTest {

    @Test
    @DisplayName("MySQL 方言生成标准 DATE_SUB 与 TIMESTAMPDIFF 语法")
    void mysqlDialect_GeneratesMysqlSyntax() {
        SqlDialect mysql = new MysqlDialect();

        String dateExpr = mysql.renderDateAfterDaysAgo("v.visit_date", 30);
        assertEquals("v.visit_date >= DATE_SUB(CURDATE(), INTERVAL 30 DAY)", dateExpr);

        String yearDiff = mysql.renderYearDiff("p.birth_date");
        assertEquals("TIMESTAMPDIFF(YEAR, p.birth_date, CURDATE())", yearDiff);

        String identifier = mysql.quoteIdentifier("order");
        assertEquals("`order`", identifier);
    }

    @Test
    @DisplayName("PostgreSQL 方言生成标准 CURRENT_DATE - INTERVAL 与 EXTRACT(YEAR) 语法")
    void postgreSqlDialect_GeneratesPostgresSyntax() {
        SqlDialect pg = new PostgreSqlDialect();

        String dateExpr = pg.renderDateAfterDaysAgo("v.visit_date", 30);
        assertEquals("v.visit_date >= CURRENT_DATE - INTERVAL '30 days'", dateExpr);

        String yearDiff = pg.renderYearDiff("p.birth_date");
        assertEquals("EXTRACT(YEAR FROM AGE(CURRENT_DATE, p.birth_date))", yearDiff);

        String identifier = pg.quoteIdentifier("order");
        assertEquals("\"order\"", identifier);
    }
}
