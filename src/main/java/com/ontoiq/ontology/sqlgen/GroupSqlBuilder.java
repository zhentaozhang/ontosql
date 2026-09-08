package com.ontoiq.ontology.sqlgen;

import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.PathPlanner;
import com.ontoiq.ontology.PathToSqlBuilder.BuildResult;
import com.ontoiq.ontology.QueryPlan;

import java.util.List;

import static com.ontoiq.ontology.sqlgen.SqlPredicateRenderer.ANCHOR_ALIAS;
import static com.ontoiq.ontology.sqlgen.SqlPredicateRenderer.COUNT_ALIAS;
import static com.ontoiq.ontology.sqlgen.SqlPredicateRenderer.DEFAULT_GROUP_COLUMN;

/**
 * 分组计数意图 SQL 生成器：
 * 支持患者锚表属性/表达式分组，及事件表列记录数分组。
 */
public class GroupSqlBuilder {

    private final OntologyModel model;
    private final SqlPredicateRenderer renderer;

    public GroupSqlBuilder(OntologyModel model, SqlPredicateRenderer renderer) {
        this.model = model;
        this.renderer = renderer;
    }

    public BuildResult build(QueryPlan plan, PathPlanner.PathPlan paths) {
        if (plan.getGroupHostClassCode() != null) {
            return buildGroupByEventColumn(plan);
        }
        String groupColumn = plan.getGroupColumn() == null ? DEFAULT_GROUP_COLUMN : plan.getGroupColumn();
        String selectExpr = ANCHOR_ALIAS + "." + groupColumn;
        String groupBy = selectExpr;
        if (plan.getGroupExpression() != null) {
            selectExpr = plan.getGroupExpression().replace("{a}", ANCHOR_ALIAS);
            groupBy = groupColumn;
        }
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT CONCAT('[', GROUP_CONCAT(CONCAT(").append(groupColumn).append(", ':', ")
                .append(COUNT_ALIAS).append(") ORDER BY ").append(groupColumn)
                .append(" SEPARATOR ', '), ']') AS group_result");
        sql.append('\n').append("FROM (SELECT ").append(selectExpr).append(" AS ").append(groupColumn);
        sql.append(", COUNT(DISTINCT ").append(ANCHOR_ALIAS).append(".patient_id) AS ").append(COUNT_ALIAS);
        sql.append('\n').append("FROM ").append(paths.getAnchorTable()).append(' ').append(ANCHOR_ALIAS);
        renderer.appendWhereClauses(sql, paths, null);
        sql.append('\n').append("GROUP BY ").append(groupBy).append(") sub");
        return BuildResult.ok(sql.toString());
    }

    /** 事件表分组：按事件表列分组数记录数（如 各名称写法 / 按是否异常 / 各药品分别开了多少条） */
    public BuildResult buildGroupByEventColumn(QueryPlan plan) {
        OntologyModel.OntMapping classMapping = model.classMapping(plan.getGroupHostClassCode());
        if (classMapping == null || classMapping.getTableName() == null || plan.getGroupColumn() == null) {
            return BuildResult.fail("事件表分组缺少物理映射，无法生成分组 SQL");
        }
        String table = classMapping.getTableName();
        String column = plan.getGroupColumn();
        List<String> predicates = renderer.eventTablePredicates(plan, plan.getGroupHostClassCode(), table);
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT CONCAT('[', GROUP_CONCAT(CONCAT(").append(column).append(", ':', ").append(COUNT_ALIAS)
                .append(") ORDER BY ").append(COUNT_ALIAS).append(" DESC, ").append(column)
                .append(" SEPARATOR ', '), ']') AS group_result");
        sql.append('\n').append("FROM (SELECT ").append(column).append(", COUNT(*) AS ").append(COUNT_ALIAS);
        sql.append('\n').append("FROM ").append(table);
        if (!predicates.isEmpty()) {
            sql.append('\n').append("WHERE ").append(String.join("\n  AND ", predicates));
        }
        sql.append('\n').append("GROUP BY ").append(column).append(") sub");
        return BuildResult.ok(sql.toString());
    }
}
