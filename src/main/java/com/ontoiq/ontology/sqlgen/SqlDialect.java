package com.ontoiq.ontology.sqlgen;

/**
 * 数据库 SQL 方言抽象接口。
 * 解耦本体问数引擎与特定底层数仓/数据库专有函数（如 MySQL DATE_SUB/TIMESTAMPDIFF 与 PostgreSQL INTERVAL/AGE）。
 */
public interface SqlDialect {

    /**
     * 渲染时间窗口断言（例如：自当前时间往前推 N 天以内的记录）。
     *
     * @param columnRef 列引用（如 v.visit_date）
     * @param days 往前追溯的天数
     * @return 方言断言字符串
     */
    String renderDateAfterDaysAgo(String columnRef, int days);

    /**
     * 渲染年龄或年差计算表达式。
     *
     * @param birthDateCol 出生日期列引用
     * @return 年差数值表达式
     */
    String renderYearDiff(String birthDateCol);

    /**
     * 渲染列名或表名标识符转义。
     *
     * @param identifier 标识符
     * @return 带引号的转义标识符
     */
    String quoteIdentifier(String identifier);
}
