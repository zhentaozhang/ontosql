package com.ontoiq.ontology.sqlgen;

/**
 * MySQL 8.0 标准方言实现。
 */
public class MysqlDialect implements SqlDialect {

    @Override
    public String renderDateAfterDaysAgo(String columnRef, int days) {
        return columnRef + " >= DATE_SUB(CURDATE(), INTERVAL " + days + " DAY)";
    }

    @Override
    public String renderYearDiff(String birthDateCol) {
        return "TIMESTAMPDIFF(YEAR, " + birthDateCol + ", CURDATE())";
    }

    @Override
    public String quoteIdentifier(String identifier) {
        return "`" + identifier + "`";
    }
}
