package com.ontoiq.ontology.sqlgen;

import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.PathPlanner;
import com.ontoiq.ontology.PathToSqlBuilder.BuildResult;
import com.ontoiq.ontology.QueryPlan;

import java.util.ArrayList;
import java.util.List;

/**
 * 实例清单意图 SQL 生成器：
 * 列举目标类宿主表为主表 DISTINCT 展示列，通过患者锚 EXISTS 关联其余约束。
 */
public class ListSqlBuilder {

    private final OntologyModel model;
    private final SqlPredicateRenderer renderer;

    public ListSqlBuilder(OntologyModel model, SqlPredicateRenderer renderer) {
        this.model = model;
        this.renderer = renderer;
    }

    public BuildResult build(QueryPlan plan, PathPlanner.PathPlan paths) {
        if (plan.getListHostClassCode() == null || plan.getListColumns() == null
                || plan.getListColumns().isEmpty()) {
            return BuildResult.fail("列举意图需要可列举的目标类（如 药品/诊断），当前问题未识别到，无法生成清单 SQL");
        }
        OntologyModel.OntMapping classMapping = model.classMapping(plan.getListHostClassCode());
        if (classMapping == null || classMapping.getTableName() == null) {
            return BuildResult.fail("列举目标类缺少物理映射，无法生成清单 SQL");
        }
        String alias = "t";
        String table = classMapping.getTableName();
        List<String> columnRefs = new ArrayList<>(plan.getListColumns().size());
        for (String column : plan.getListColumns()) {
            columnRefs.add(alias + "." + column);
        }
        List<String> pieces = new ArrayList<>();
        if (!paths.getSegments().isEmpty()) {
            pieces.add(renderer.anchorExists(paths, alias));
        }
        if (plan.getListRowConstraint() != null) {
            pieces.addAll(renderer.constraintPredicates(plan.getListRowConstraint(), alias));
        }
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT DISTINCT ").append(String.join(", ", columnRefs));
        sql.append('\n').append("FROM ").append(table).append(' ').append(alias);
        if (!pieces.isEmpty()) {
            sql.append('\n').append("WHERE ").append(String.join("\n  AND ", pieces));
        }
        sql.append('\n').append("ORDER BY ").append(columnRefs.get(0));
        return BuildResult.ok(sql.toString());
    }
}
