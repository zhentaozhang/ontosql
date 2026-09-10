package com.ontoiq.ontology.reasoning;

import com.ontoiq.ontology.Mention;
import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.QueryPlan;
import com.ontoiq.ontology.RelationLinker;
import com.ontoiq.trace.TraceContext;

import java.util.ArrayList;
import java.util.List;

import static com.ontoiq.ontology.reasoning.ReasoningSupport.constraintOfHost;

/**
 * 实体与类约束解析器：
 * (a) 同义归一（同义词表映射）；(b) 子类闭包（SUBCLASS_CLOSURE）；否定词典检测与约束合并。
 */
public class InstanceConstraintResolver {

    private static final String RULE_SYNONYM = "同义词表";
    private static final String RULE_SUBCLASS = "SUBCLASS_CLOSURE";

    /** 否定提示词：提及前出现即视为排除语义（NOT 谓词） */
    private static final List<String> NEGATION_CUES = List.of("不含", "排除", "除外", "剔除", "去掉", "而非");

    private final OntologyModel model;

    public InstanceConstraintResolver(OntologyModel model) {
        this.model = model;
    }

    public void apply(QueryPlan plan, TraceContext.TraceStep step) {
        for (Mention mention : plan.getMentions()) {
            if (!mention.isEntity()) {
                continue;
            }
            if (mention.getInstanceCode() != null) {
                buildInstanceConstraint(plan, step, mention);
            } else if (mention.getClassCode() != null) {
                buildClassConstraint(plan, step, mention);
            }
        }
    }

    private void buildInstanceConstraint(QueryPlan plan, TraceContext.TraceStep step, Mention mention) {
        OntologyModel.OntInstance instance = model.instanceByCode(mention.getInstanceCode());
        if (instance == null) {
            return;
        }
        if (Mention.VIA_SYNONYM.equals(mention.getVia())) {
            step.kv("同义归一", mention.getText(), instance.getCode() + " " + instance.getNameCn(), RULE_SYNONYM);
        }
        OntologyModel.OntMapping mapping = model.instanceMapping(instance.getCode());
        if (mapping == null || mapping.getTableName() == null) {
            plan.addWarning("实例 " + instance.getCode() + " 缺少映射，无法生成谓词");
            step.text("实例 " + instance.getNameCn() + "（" + instance.getCode() + "）缺少物理映射，已跳过", "warn");
            return;
        }
        OntologyModel.OntClass host = model.classOfTable(mapping.getTableName());
        if (host == null) {
            plan.addWarning("表 " + mapping.getTableName() + " 未映射到任何本体类");
            step.text("实例 " + instance.getNameCn() + " 的宿主表 " + mapping.getTableName() + " 无类映射", "warn");
            return;
        }
        QueryPlan.Constraint constraint = mergeableInstanceConstraint(plan, host.getCode(), instance.getCode(),
                mention);
        if (constraint == null) {
            constraint = new QueryPlan.Constraint(mention.getText(), mention.getBegin());
            constraint.setHostClassCode(host.getCode());
            constraint.setNegative(negatedBefore(plan.getQuestion(), mention.getBegin()));
            constraint.setLastMentionEnd(mention.getEnd());
            plan.getConstraints().add(constraint);
            if (constraint.isNegative()) {
                step.kv("否定识别", "不含/排除 " + mention.getText(), instance.getCode() + " 取 NOT 谓词",
                        "否定词典");
            }
        } else {
            constraint.setLastMentionEnd(mention.getEnd());
        }
        if (!constraint.getInstanceCodes().contains(instance.getCode())) {
            constraint.getInstanceCodes().add(instance.getCode());
        }
    }

    /** 提及前 3 字符窗口内是否出现否定提示词 */
    private boolean negatedBefore(String question, Integer begin) {
        if (question == null || begin == null) {
            return false;
        }
        int from = Math.max(0, begin.intValue() - 3);
        String window = question.substring(from, begin.intValue());
        for (String cue : NEGATION_CUES) {
            if (window.contains(cue)) {
                return true;
            }
        }
        return false;
    }

    private QueryPlan.Constraint mergeableInstanceConstraint(QueryPlan plan, String hostClassCode,
            String instanceCode, Mention mention) {
        QueryPlan.Constraint candidate = constraintOfHost(plan, hostClassCode);
        if (candidate == null) {
            return null;
        }
        if (candidate.getInstanceCodes().contains(instanceCode)) {
            return candidate;
        }
        if (orConnected(plan.getQuestion(), candidate.getLastMentionEnd(), mention.getBegin())) {
            return candidate;
        }
        return null;
    }

    private boolean orConnected(String question, Integer fromEnd, Integer toBegin) {
        if (question == null || fromEnd == null || toBegin == null) {
            return false;
        }
        if (fromEnd.intValue() >= toBegin.intValue()) {
            return false;
        }
        return question.substring(fromEnd.intValue(), toBegin.intValue()).contains("或");
    }

    private void buildClassConstraint(QueryPlan plan, TraceContext.TraceStep step, Mention mention) {
        OntologyModel.OntClass clazz = model.classByCode(mention.getClassCode());
        if (clazz == null) {
            return;
        }
        if (RelationLinker.ANCHOR_CLASS.equals(clazz.getCode())) {
            return;
        }
        List<OntologyModel.OntInstance> closure = model.instancesOfClosure(clazz.getCode());
        if (closure.isEmpty()) {
            if (ValueConstraintAttacher.isMeasureHostMention(model, plan, mention)) {
                step.text("类 " + clazz.getNameCn() + " 闭包内无实例，按数值度量宿主处理", "info");
                return;
            }
            plan.addWarning("类 " + clazz.getNameCn() + " 无实例，问题超纲");
            step.text("类 " + clazz.getNameCn() + " 闭包内无实例，无法生成过滤条件", "warn");
            return;
        }
        step.kv("子类闭包", clazz.getNameCn(), closure.size() + " 个实例", RULE_SUBCLASS);
        List<List<String>> rows = new ArrayList<>(closure.size());
        for (OntologyModel.OntInstance instance : closure) {
            OntologyModel.OntClass owner = model.classByCode(instance.getClassCode());
            rows.add(List.of(instance.getCode(), instance.getNameCn(),
                    owner == null ? instance.getClassCode() : owner.getNameCn()));
        }
        step.kvTable(List.of("编码", "名称", "所属类"), rows);

        String hostClass = null;
        List<String> codes = new ArrayList<>();
        for (OntologyModel.OntInstance instance : closure) {
            OntologyModel.OntMapping mapping = model.instanceMapping(instance.getCode());
            if (mapping == null || mapping.getTableName() == null) {
                continue;
            }
            OntologyModel.OntClass host = model.classOfTable(mapping.getTableName());
            if (host == null) {
                continue;
            }
            if (hostClass == null) {
                hostClass = host.getCode();
            }
            if (hostClass.equals(host.getCode()) && !codes.contains(instance.getCode())) {
                codes.add(instance.getCode());
            }
        }
        if (hostClass == null || codes.isEmpty()) {
            plan.addWarning("类 " + clazz.getNameCn() + " 的实例均缺少物理映射");
            return;
        }
        QueryPlan.Constraint constraint = mergeableClassConstraint(plan, hostClass, codes, mention);
        if (constraint == null) {
            constraint = new QueryPlan.Constraint(mention.getText(), mention.getBegin());
            constraint.setHostClassCode(hostClass);
            constraint.setNegative(negatedBefore(plan.getQuestion(), mention.getBegin()));
            constraint.setFromClassMention(true);
            plan.getConstraints().add(constraint);
            if (constraint.isNegative()) {
                step.kv("否定识别", "不含/排除 " + mention.getText(), clazz.getNameCn() + " 闭包 "
                        + codes.size() + " 例取 NOT 谓词", "否定词典");
            }
        }
        constraint.setLastMentionEnd(mention.getEnd());
        for (String code : codes) {
            if (!constraint.getInstanceCodes().contains(code)) {
                constraint.getInstanceCodes().add(code);
            }
        }
    }

    private QueryPlan.Constraint mergeableClassConstraint(QueryPlan plan, String hostClassCode,
            List<String> codes, Mention mention) {
        QueryPlan.Constraint candidate = constraintOfHost(plan, hostClassCode);
        if (candidate == null) {
            return null;
        }
        if (!candidate.getInstanceCodes().isEmpty() && candidate.getInstanceCodes().containsAll(codes)) {
            return candidate;
        }
        if (orConnected(plan.getQuestion(), candidate.getLastMentionEnd(), mention.getBegin())) {
            return candidate;
        }
        return null;
    }
}
