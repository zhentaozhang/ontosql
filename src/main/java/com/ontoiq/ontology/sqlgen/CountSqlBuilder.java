package com.ontoiq.ontology.sqlgen;

import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.PathPlanner;
import com.ontoiq.ontology.PathToSqlBuilder.BuildResult;
import com.ontoiq.ontology.QueryPlan;

import java.util.List;

import static com.ontoiq.ontology.sqlgen.SqlPredicateRenderer.ANCHOR_ALIAS;
import static com.ontoiq.ontology.sqlgen.SqlPredicateRenderer.COUNT_COLUMN;

/**
 * 计数意图 SQL 生成器：
 * 支持患者数去重计数与特定事件表记录数计数。
 */
public class CountSqlBuilder {

    private final OntologyModel model;
    private final SqlPredicateRenderer renderer;

    public CountSqlBuilder(OntologyModel model, SqlPredicateRenderer renderer) {
        this.model = model;
        this.renderer = renderer;
    }

    public BuildResult build(QueryPlan plan, PathPlanner.PathPlan paths) {
        if (plan.getRecordCountClassCode() != null) {
            return buildRecordCount(plan);
        }
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT COUNT(DISTINCT ").append(ANCHOR_ALIAS).append(".patient_id) AS ").append(COUNT_COLUMN);
        sql.append('\n').append("FROM ").append(paths.getAnchorTable()).append(' ').append(ANCHOR_ALIAS);
        renderer.appendWhereClauses(sql, paths, null);
        return BuildResult.ok(sql.toString());
    }

    /** 记录数模式：直接数事件表行数（SELECT COUNT(*) FROM 事件表 [WHERE 谓词]） */
    public BuildResult buildRecordCount(QueryPlan plan) {
        OntologyModel.OntMapping classMapping = model.classMapping(plan.getRecordCountClassCode());
        if (classMapping == null || classMapping.getTableName() == null) {
            return BuildResult.fail("记录数意图缺少事件类物理映射，无法生成 SQL");
        }
        String table = classMapping.getTableName();
        QueryPlan.Constraint constraint = renderer.constraintOfHost(plan, plan.getRecordCountClassCode());
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT COUNT(*) AS record_count\nFROM ").append(table);
        if (constraint != null) {
            List<String> predicates = renderer.constraintPredicates(constraint, table);
            if (!predicates.isEmpty()) {
                sql.append('\n').append("WHERE ").append(String.join("\n  AND ", predicates));
            }
        }
        return BuildResult.ok(sql.toString());
    }
}
