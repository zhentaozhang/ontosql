package com.ontoiq.ontology.sqlgen;

import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.PathPlanner;
import com.ontoiq.ontology.PathToSqlBuilder.BuildResult;
import com.ontoiq.ontology.QueryPlan;

import java.util.ArrayList;
import java.util.List;

import static com.ontoiq.ontology.sqlgen.SqlPredicateRenderer.ANCHOR_ALIAS;

/**
 * 比例意图 SQL 生成器：
 * 计算目标人群在基准人群中的比例 (ROUND(COUNT(DISTINCT CASE WHEN num_exists THEN p.patient_id END) * 100.0 / NULLIF(COUNT(DISTINCT p.patient_id), 0), 2) AS ratio_pct)。
 */
public class RatioSqlBuilder {

    private final OntologyModel model;
    private final SqlPredicateRenderer renderer;

    public RatioSqlBuilder(OntologyModel model, SqlPredicateRenderer renderer) {
        this.model = model;
        this.renderer = renderer;
    }

    public BuildResult build(QueryPlan plan, PathPlanner.PathPlan paths) {
        List<QueryPlan.Constraint> numConstraints = plan.getRatioTarget().getNumeratorConstraints();
        List<QueryPlan.Constraint> denConstraints = plan.getRatioTarget().getDenominatorConstraints();

        List<PathPlanner.PathSegment> numSegments = new ArrayList<>();
        List<PathPlanner.PathSegment> denSegments = new ArrayList<>();

        for (PathPlanner.PathSegment segment : paths.getSegments()) {
            if (numConstraints.contains(segment.getConstraint())) {
                numSegments.add(segment);
            } else if (denConstraints.contains(segment.getConstraint())) {
                denSegments.add(segment);
            } else {
                denSegments.add(segment);
            }
        }

        if (numSegments.isEmpty() && !paths.getSegments().isEmpty()) {
            PathPlanner.PathSegment last = paths.getSegments().get(paths.getSegments().size() - 1);
            numSegments.add(last);
            denSegments.remove(last);
        }

        if (numSegments.isEmpty()) {
            return BuildResult.fail("比例意图未识别到分子条件，无法生成 SQL");
        }

        List<String> numConditions = new ArrayList<>(numSegments.size());
        for (PathPlanner.PathSegment seg : numSegments) {
            numConditions.add(segmentCondition(seg));
        }
        String numCondition = String.join("\n                AND ", numConditions);

        StringBuilder sql = new StringBuilder();
        sql.append("SELECT ROUND(\n");
        sql.append("         COUNT(DISTINCT CASE WHEN ").append(numCondition).append("\n");
        sql.append("                THEN ").append(ANCHOR_ALIAS).append(".patient_id END) * 100.0 /\n");
        sql.append("         NULLIF(COUNT(DISTINCT ").append(ANCHOR_ALIAS).append(".patient_id), 0),\n");
        sql.append("         2\n");
        sql.append("       ) AS ratio_pct\n");
        sql.append("FROM ").append(paths.getAnchorTable()).append(' ').append(ANCHOR_ALIAS);

        if (!denSegments.isEmpty()) {
            List<String> denPieces = new ArrayList<>();
            for (PathPlanner.PathSegment seg : denSegments) {
                denPieces.add(segmentCondition(seg));
            }
            sql.append('\n').append("WHERE ").append(String.join("\n  AND ", denPieces));
        }

        return BuildResult.ok(sql.toString());
    }

    private String segmentCondition(PathPlanner.PathSegment seg) {
        if (ANCHOR_ALIAS.equals(seg.getAlias()) || seg.getHops().isEmpty()) {
            List<String> preds = renderer.predicatesOf(seg);
            return preds.isEmpty() ? "1 = 1" : String.join(" AND ", preds);
        }
        return renderer.existsBlock(seg);
    }
}
