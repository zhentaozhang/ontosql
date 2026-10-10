package com.ontoiq.ontology.sqlgen;

import com.ontoiq.ontology.OntologyFixtures;
import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.PathPlanner;
import com.ontoiq.ontology.PathToSqlBuilder.BuildResult;
import com.ontoiq.ontology.QueryPlan;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlGenBuildersTest {

    private OntologyModel model;
    private SqlPredicateRenderer renderer;
    private CountSqlBuilder countBuilder;
    private GroupSqlBuilder groupBuilder;
    private TopNSqlBuilder topNBuilder;
    private AvgSqlBuilder avgBuilder;
    private ListSqlBuilder listBuilder;

    @BeforeEach
    void setUp() {
        model = OntologyFixtures.fullModel();
        renderer = new SqlPredicateRenderer(model);
        countBuilder = new CountSqlBuilder(model, renderer);
        groupBuilder = new GroupSqlBuilder(model, renderer);
        topNBuilder = new TopNSqlBuilder(model, renderer);
        avgBuilder = new AvgSqlBuilder(renderer);
        listBuilder = new ListSqlBuilder(model, renderer);
    }

    @Test
    void countSqlBuilderHandlesRecordCountMissingMapping() {
        QueryPlan plan = new QueryPlan();
        plan.setRecordCountClassCode("CLS_NON_EXISTENT");
        BuildResult result = countBuilder.buildRecordCount(plan);
        assertFalse(result.isOk());
        assertNotNull(result.getError());
        assertTrue(result.getError().contains("缺少事件类物理映射"));
    }

    @Test
    void groupSqlBuilderHandlesMissingMapping() {
        QueryPlan plan = new QueryPlan();
        plan.setGroupHostClassCode("CLS_NON_EXISTENT");
        plan.setGroupColumn("test_col");
        BuildResult result = groupBuilder.buildGroupByEventColumn(plan);
        assertFalse(result.isOk());
        assertNotNull(result.getError());
        assertTrue(result.getError().contains("事件表分组缺少物理映射"));
    }

    @Test
    void groupSqlBuilderRejectsIllegalAnchorGroupColumn() {
        QueryPlan plan = new QueryPlan();
        plan.setGroupColumn("region; DROP TABLE ont_instance");
        PathPlanner.PathPlan paths = new PathPlanner.PathPlan();
        paths.setOk(true);
        paths.setAnchorTable("dim_patient");
        BuildResult result = groupBuilder.build(plan, paths);
        assertFalse(result.isOk());
        assertTrue(result.getError().contains("非法分组列名"));
    }

    @Test
    void groupSqlBuilderRejectsIllegalEventGroupColumn() {
        QueryPlan plan = new QueryPlan();
        plan.setGroupHostClassCode("CLS_DIAGNOSIS");
        plan.setGroupColumn("disease_name) FROM x --");
        BuildResult result = groupBuilder.buildGroupByEventColumn(plan);
        assertFalse(result.isOk());
        assertTrue(result.getError().contains("非法分组列名"));
    }

    @Test
    void topNSqlBuilderHandlesMissingMapping() {
        QueryPlan plan = new QueryPlan();
        plan.setTopNGroupClassCode("CLS_NON_EXISTENT");
        plan.setTopNGroupColumn("test_col");
        BuildResult result = topNBuilder.buildTopNByCount(plan);
        assertFalse(result.isOk());
        assertNotNull(result.getError());
        assertTrue(result.getError().contains("按计数 TopN 缺少事件类分组列映射"));
    }

    @Test
    void avgSqlBuilderFailsWhenNoValueSegment() {
        QueryPlan plan = new QueryPlan();
        PathPlanner.PathPlan paths = new PathPlanner.PathPlan();
        paths.setOk(true);
        paths.setAnchorTable("dim_patient");
        BuildResult result = avgBuilder.build(plan, paths);
        assertFalse(result.isOk());
        assertNotNull(result.getError());
        assertTrue(result.getError().contains("均值问题需要可度量的数值条件"));
    }

    @Test
    void listSqlBuilderFailsWhenMissingHostClassOrColumns() {
        QueryPlan plan = new QueryPlan();
        PathPlanner.PathPlan paths = new PathPlanner.PathPlan();
        paths.setOk(true);
        paths.setAnchorTable("dim_patient");
        BuildResult result = listBuilder.build(plan, paths);
        assertFalse(result.isOk());
        assertNotNull(result.getError());
        assertTrue(result.getError().contains("列举意图需要可列举的目标类"));

        plan.setListHostClassCode("CLS_NON_EXISTENT");
        plan.setListColumns(List.of("col1"));
        BuildResult result2 = listBuilder.build(plan, paths);
        assertFalse(result2.isOk());
        assertTrue(result2.getError().contains("列举目标类缺少物理映射"));
    }

    @Test
    void ratioSqlBuilderFailsWhenNoSegments() {
        QueryPlan plan = new QueryPlan();
        plan.setIntent(com.ontoiq.ontology.Mention.INTENT_RATIO);
        PathPlanner.PathPlan paths = new PathPlanner.PathPlan();
        paths.setOk(true);
        paths.setAnchorTable("dim_patient");

        RatioSqlBuilder ratioBuilder = new RatioSqlBuilder(model, renderer);
        BuildResult result = ratioBuilder.build(plan, paths);
        assertFalse(result.isOk());
        assertTrue(result.getError().contains("比例意图未识别到分子条件"));
    }

    @Test
    void ratioSqlBuilderGeneratesValidSqlWithNumeratorAndDenominator() {
        QueryPlan plan = new QueryPlan();
        plan.setIntent(com.ontoiq.ontology.Mention.INTENT_RATIO);
        QueryPlan.Constraint den = new QueryPlan.Constraint("2型糖尿病", 0);
        den.getInstanceCodes().add("E11");
        den.setHostClassCode("CLS_DIAGNOSIS");
        plan.getRatioTarget().getDenominatorConstraints().add(den);

        QueryPlan.Constraint num = new QueryPlan.Constraint("二甲双胍", 15);
        num.getInstanceCodes().add("D_METFORMIN");
        num.setHostClassCode("CLS_MEDICATION");
        plan.getRatioTarget().getNumeratorConstraints().add(num);

        PathPlanner.PathPlan paths = new PathPlanner.PathPlan();
        paths.setOk(true);
        paths.setAnchorTable("dim_patient");

        PathPlanner.PathSegment denSeg = new PathPlanner.PathSegment();
        denSeg.setConstraint(den);
        denSeg.setAlias("d");
        PathPlanner.PathHop denHop = new PathPlanner.PathHop();
        denHop.setFromClassCode("CLS_PERSON");
        denHop.setToClassCode("CLS_DISEASE");
        denHop.setTableName("fact_diagnosis");
        denHop.setJoinCondition("{t}.patient_id = {a}.patient_id");
        denSeg.getHops().add(denHop);
        paths.getSegments().add(denSeg);

        PathPlanner.PathSegment numSeg = new PathPlanner.PathSegment();
        numSeg.setConstraint(num);
        numSeg.setAlias("m");
        PathPlanner.PathHop numHop = new PathPlanner.PathHop();
        numHop.setFromClassCode("CLS_PERSON");
        numHop.setToClassCode("CLS_DRUG");
        numHop.setTableName("fact_medication");
        numHop.setJoinCondition("{t}.patient_id = {a}.patient_id");
        numSeg.getHops().add(numHop);
        paths.getSegments().add(numSeg);

        RatioSqlBuilder ratioBuilder = new RatioSqlBuilder(model, renderer);
        BuildResult result = ratioBuilder.build(plan, paths);

        assertTrue(result.isOk(), "应成功生成比例 SQL");
        assertNotNull(result.getSql());
        assertTrue(result.getSql().contains("ratio_pct"), "SQL 必须输出 ratio_pct 别名");
        assertTrue(result.getSql().contains("COUNT(DISTINCT CASE WHEN"), "SQL 必须包含条件计数");
        assertTrue(result.getSql().contains("WHERE EXISTS"), "SQL 必须包含分母基准人群过滤");
    }

    @Test
    void avgSqlBuilderGeneratesAnchorAttributeSql() {
        QueryPlan plan = new QueryPlan();
        plan.setAvgOnAnchor(true);
        plan.setAvgAttributeCode("ATTR_AGE");
        plan.setAvgExpression("TIMESTAMPDIFF(YEAR, {t}.birth_date, CURDATE())");

        PathPlanner.PathPlan paths = new PathPlanner.PathPlan();
        paths.setOk(true);
        paths.setAnchorTable("dim_patient");

        BuildResult result = avgBuilder.build(plan, paths);

        assertTrue(result.isOk(), "应在锚表度量属性上生成均值 SQL");
        assertTrue(result.getSql().contains("AVG(TIMESTAMPDIFF(YEAR, p.birth_date, CURDATE()))"),
                "表达式占位符 {t} 应替换为锚别名 p");
        assertTrue(result.getSql().contains(", 1) AS avg_age"),
                "年龄均值应保留 1 位小数并输出 avg_age 别名");
    }
}
