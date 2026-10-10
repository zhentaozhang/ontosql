package com.ontoiq.ontology.sqlgen;

/**
 * PostgreSQL / Greenplum / Redshift 标准方言实现。
 */
public class PostgreSqlDialect implements SqlDialect {

    @Override
    public String renderDateAfterDaysAgo(String columnRef, int days) {
        return columnRef + " >= CURRENT_DATE - INTERVAL '" + days + " days'";
    }

    @Override
    public String renderYearDiff(String birthDateCol) {
        return "EXTRACT(YEAR FROM AGE(CURRENT_DATE, " + birthDateCol + "))";
    }

    @Override
    public String quoteIdentifier(String identifier) {
        return "\"" + identifier + "\"";
    }
}
