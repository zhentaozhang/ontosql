package com.ontoiq.ontology;

import com.ontoiq.ontology.sqlgen.AvgSqlBuilder;
import com.ontoiq.ontology.sqlgen.CountSqlBuilder;
import com.ontoiq.ontology.sqlgen.GroupSqlBuilder;
import com.ontoiq.ontology.sqlgen.ListSqlBuilder;
import com.ontoiq.ontology.sqlgen.RatioSqlBuilder;
import com.ontoiq.ontology.sqlgen.SqlPredicateRenderer;
import com.ontoiq.ontology.sqlgen.TopNSqlBuilder;

/**
 * 路径段 + 约束 -> EXISTS 模板 SQL 路由器。
 * 协调各意图专用的 SQL 构建器（计数/分组/TopN/均值/清单/比例），由公共 SqlPredicateRenderer 共享谓词与 EXISTS 渲染。
 */
public class PathToSqlBuilder {

    private final CountSqlBuilder countBuilder;
    private final GroupSqlBuilder groupBuilder;
    private final TopNSqlBuilder topNBuilder;
    private final AvgSqlBuilder avgBuilder;
    private final ListSqlBuilder listBuilder;
    private final RatioSqlBuilder ratioBuilder;

    public PathToSqlBuilder(OntologyModel model) {
        SqlPredicateRenderer renderer = new SqlPredicateRenderer(model);
        this.countBuilder = new CountSqlBuilder(model, renderer);
        this.groupBuilder = new GroupSqlBuilder(model, renderer);
        this.topNBuilder = new TopNSqlBuilder(model, renderer);
        this.avgBuilder = new AvgSqlBuilder(renderer);
        this.listBuilder = new ListSqlBuilder(model, renderer);
        this.ratioBuilder = new RatioSqlBuilder(model, renderer);
    }

    /**
     * 生成 SQL；无法满足意图前提（如 TopN/均值无数值条件）时返回可解释错误。
     */
    public BuildResult build(QueryPlan plan, PathPlanner.PathPlan paths) {
        if (!paths.isOk()) {
            return BuildResult.fail(paths.getError());
        }
        String intent = plan.getIntent() == null ? Mention.INTENT_COUNT : plan.getIntent();
        switch (intent) {
            case Mention.INTENT_AVG:
                return avgBuilder.build(plan, paths);
            case Mention.INTENT_TOP_N:
                return topNBuilder.build(plan, paths);
            case Mention.INTENT_GROUP:
                return groupBuilder.build(plan, paths);
            case Mention.INTENT_LIST:
                return listBuilder.build(plan, paths);
            case Mention.INTENT_RATIO:
                return ratioBuilder.build(plan, paths);
            default:
                return countBuilder.build(plan, paths);
        }
    }

    /** 生成结果 */
    public static class BuildResult {
        private boolean ok;
        private String sql;
        private String error;

        public static BuildResult ok(String sql) {
            BuildResult result = new BuildResult();
            result.setOk(true);
            result.setSql(sql);
            return result;
        }

        public static BuildResult fail(String error) {
            BuildResult result = new BuildResult();
            result.setOk(false);
            result.setError(error);
            return result;
        }

        public boolean isOk() { return ok; }
        public void setOk(boolean ok) { this.ok = ok; }
        public String getSql() { return sql; }
        public void setSql(String sql) { this.sql = sql; }
        public String getError() { return error; }
        public void setError(String error) { this.error = error; }
    }
}
