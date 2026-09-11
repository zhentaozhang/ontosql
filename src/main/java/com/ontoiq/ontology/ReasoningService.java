package com.ontoiq.ontology;

import com.ontoiq.ontology.reasoning.AmbiguityDetector;
import com.ontoiq.ontology.reasoning.InstanceConstraintResolver;
import com.ontoiq.ontology.reasoning.IntentResolver;
import com.ontoiq.ontology.reasoning.ReasoningSupport;
import com.ontoiq.ontology.reasoning.TimeConstraintAttacher;
import com.ontoiq.ontology.reasoning.ValueConstraintAttacher;
import com.ontoiq.trace.TraceContext;

/**
 * 本体推理编排器：
 * 编排 (a) 同义归一与子类闭包；(b) 时间就近挂靠；(c) 值域校验与度量约束；
 * (d) 意图与目标解析；(e) 歧义检测。
 * 领域规则与具体阶段处理已分工下沉至 com.ontoiq.ontology.reasoning 独立组件，
 * 此处作为稳定单一编排入口。
 */
public class ReasoningService {

    private final OntologyModel model;
    private final InstanceConstraintResolver instanceResolver;
    private final TimeConstraintAttacher timeAttacher;
    private final ValueConstraintAttacher valueAttacher;
    private final IntentResolver intentResolver;
    private final AmbiguityDetector ambiguityDetector;

    public ReasoningService(OntologyModel model) {
        this.model = model;
        this.instanceResolver = new InstanceConstraintResolver(model);
        this.timeAttacher = new TimeConstraintAttacher(model);
        this.valueAttacher = new ValueConstraintAttacher(model);
        this.intentResolver = new IntentResolver(model);
        this.ambiguityDetector = new AmbiguityDetector(model);
    }

    /**
     * 就地丰富计划：同义归一、子类闭包、时间挂靠、值域校验、意图识别、
     * 分组/记录数/TopN 目标解析、枚举值过滤、歧义检测。
     */
    public void apply(QueryPlan plan, TraceContext.TraceStep step) {
        instanceResolver.apply(plan, step);
        timeAttacher.apply(plan, step);
        valueAttacher.apply(plan, step);
        intentResolver.resolveIntent(plan, step);
        intentResolver.resolveIntentTargets(plan, step);
        ambiguityDetector.apply(plan, step);
    }

    /** 宿主事件类：实例映射表名 -> 类映射反查 */
    public String hostOfInstance(String instanceCode) {
        return ReasoningSupport.hostOfInstance(model, instanceCode);
    }

    public String tableNameOf(String classCode) {
        return ReasoningSupport.tableNameOf(model, classCode);
    }

    /** 数值展示：7.0 -> 7，7.5 -> 7.5 */
    public static String formatNumber(Double value) {
        return ReasoningSupport.formatNumber(value);
    }
}
