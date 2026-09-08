package com.ontoiq.ontology.sqlgen;

import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.PathPlanner;
import com.ontoiq.ontology.PathToSqlBuilder.BuildResult;
import com.ontoiq.ontology.QueryPlan;

import java.util.List;

import static com.ontoiq.ontology.sqlgen.SqlPredicateRenderer.ANCHOR_ALIAS;
import static com.ontoiq.ontology.sqlgen.SqlPredicateRenderer.COUNT_ALIAS;
import static com.ontoiq.ontology.sqlgen.SqlPredicateRenderer.DEFAULT_LIMIT;

/**
 * TopN 意图 SQL 生成器：
 * 支持数值度量列 TopN 与事件表计数 TopN。
 */
public class TopNSqlBuilder {

    private final OntologyModel model;
    private final SqlPredicateRenderer renderer;

    public TopNSqlBuilder(OntologyModel model, SqlPredicateRenderer renderer) {
        this.model = model;
        this.renderer = renderer;
    }

    public BuildResult build(QueryPlan plan, PathPlanner.PathPlan paths) {
        if (plan.getTopNGroupClassCode() != null) {
            return buildTopNByCount(plan);
        }
        PathPlanner.PathSegment valueSegment = renderer.valueSegment(paths);
        if (valueSegment == null) {
            return BuildResult.fail("TopN 需要可排序的数值条件（如 HbA1c 大于 7），当前问题缺少度量约束，无法生成排名 SQL");
        }
        String valueColumn = renderer.measureColumnOf(valueSegment);
        String valueExpr = valueSegment.getAlias() + "." + valueColumn;
        long limit = plan.getTopN() == null ? DEFAULT_LIMIT : plan.getTopN().longValue();
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT ").append(ANCHOR_ALIAS).append(".patient_id AS patient_id");
        sql.append(", ").append(valueExpr).append(" AS ").append(valueColumn);
        sql.append('\n').append("FROM ").append(paths.getAnchorTable()).append(' ').append(ANCHOR_ALIAS);
        sql.append('\n').append("JOIN ").append(valueSegment.getTableName()).append(' ')
                .append(valueSegment.getAlias());
        sql.append(" ON ").append(renderer.substitute(valueSegment.getJoinCondition(), valueSegment.getAlias(),
                ANCHOR_ALIAS));
        renderer.appendWhereClauses(sql, paths, valueSegment);
        sql.append('\n').append("ORDER BY ").append(valueExpr).append(" DESC");
        sql.append('\n').append("LIMIT ").append(limit);
        return BuildResult.ok(sql.toString());
    }

    /** 按计数 TopN：事件表分组列按记录数排名（如 就诊量最高的前五科室；含否定排除时改写队列 EXISTS） */
    public BuildResult buildTopNByCount(QueryPlan plan) {
        OntologyModel.OntMapping classMapping = model.classMapping(plan.getTopNGroupClassCode());
        if (classMapping == null || classMapping.getTableName() == null
                || plan.getTopNGroupColumn() == null) {
            return BuildResult.fail("按计数 TopN 缺少事件类分组列映射，无法生成排名 SQL");
        }
        String table = classMapping.getTableName();
        String column = plan.getTopNGroupColumn();
        long limit = plan.getTopN() == null ? DEFAULT_LIMIT : plan.getTopN().longValue();
        List<String> predicates = renderer.eventTablePredicates(plan, plan.getTopNGroupClassCode(), table);
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT CONCAT('[', GROUP_CONCAT(CONCAT(").append(column).append(", ':', ").append(COUNT_ALIAS)
                .append(") ORDER BY ").append(COUNT_ALIAS).append(" DESC, ").append(column)
                .append(" SEPARATOR ', '), ']') AS top_result");
        sql.append('\n').append("FROM (SELECT ").append(column).append(", COUNT(*) AS ").append(COUNT_ALIAS);
        sql.append('\n').append("FROM ").append(table);
        if (!predicates.isEmpty()) {
            sql.append('\n').append("WHERE ").append(String.join("\n  AND ", predicates));
        }
        sql.append('\n').append("GROUP BY ").append(column);
        sql.append('\n').append("ORDER BY ").append(COUNT_ALIAS).append(" DESC, ").append(column);
        sql.append('\n').append("LIMIT ").append(limit).append(") sub");
        return BuildResult.ok(sql.toString());
    }
}
