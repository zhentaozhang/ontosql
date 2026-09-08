package com.ontoiq.ontology.sqlgen;

import com.ontoiq.ontology.PathPlanner;
import com.ontoiq.ontology.PathToSqlBuilder.BuildResult;
import com.ontoiq.ontology.QueryPlan;

import static com.ontoiq.ontology.sqlgen.SqlPredicateRenderer.ANCHOR_ALIAS;

/**
 * 均值意图 SQL 生成器：
 * 支持患者锚表度量属性（如年龄 ROUND(AVG(TIMESTAMPDIFF(YEAR, p.birth_date, CURDATE())), 1)）
 * 及度量事件表（如检验结果 ROUND(AVG(t1.result_value), 2)）。
 */
public class AvgSqlBuilder {

    private final SqlPredicateRenderer renderer;

    public AvgSqlBuilder(SqlPredicateRenderer renderer) {
        this.renderer = renderer;
    }

    public BuildResult build(QueryPlan plan, PathPlanner.PathPlan paths) {
        // 分支 A：锚表度量属性（如患者年龄）
        if (plan.isAvgOnAnchor() && (plan.getAvgExpression() != null || plan.getAvgColumnName() != null)) {
            String expr = plan.getAvgExpression() != null
                    ? plan.getAvgExpression().replace("{t}", ANCHOR_ALIAS).replace("{a}", ANCHOR_ALIAS)
                    : ANCHOR_ALIAS + "." + plan.getAvgColumnName();
            int scale = "ATTR_AGE".equals(plan.getAvgAttributeCode()) ? 1 : 2;
            String aliasName = "ATTR_AGE".equals(plan.getAvgAttributeCode()) ? "avg_age"
                    : (plan.getAvgColumnName() != null ? "avg_" + plan.getAvgColumnName() : "avg_val");

            StringBuilder sql = new StringBuilder();
            sql.append("SELECT ROUND(AVG(").append(expr).append("), ").append(scale)
                    .append(") AS ").append(aliasName);
            sql.append('\n').append("FROM ").append(paths.getAnchorTable()).append(' ').append(ANCHOR_ALIAS);
            renderer.appendWhereClauses(sql, paths, null);
            return BuildResult.ok(sql.toString());
        }

        // 分支 B：事件表度量字段（如检验结果值、用药剂量）
        PathPlanner.PathSegment valueSegment = renderer.valueSegment(paths);
        if (valueSegment != null) {
            String column = renderer.measureColumnOf(valueSegment);
            StringBuilder sql = new StringBuilder();
            sql.append("SELECT ROUND(AVG(").append(valueSegment.getAlias()).append('.').append(column)
                    .append("), 2) AS avg_").append(column);
            sql.append('\n').append("FROM ").append(paths.getAnchorTable()).append(' ').append(ANCHOR_ALIAS);
            sql.append('\n').append("JOIN ").append(valueSegment.getTableName()).append(' ')
                    .append(valueSegment.getAlias());
            sql.append(" ON ").append(renderer.substitute(valueSegment.getJoinCondition(), valueSegment.getAlias(),
                    ANCHOR_ALIAS));
            renderer.appendWhereClauses(sql, paths, valueSegment);
            return BuildResult.ok(sql.toString());
        }

        return BuildResult.fail("均值问题需要可度量的数值条件（如 HbA1c 大于 7），当前问题缺少度量约束，无法生成均值 SQL");
    }
}
