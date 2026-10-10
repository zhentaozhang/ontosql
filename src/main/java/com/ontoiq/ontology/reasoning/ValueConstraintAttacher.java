package com.ontoiq.ontology.reasoning;

import com.ontoiq.ontology.Mention;
import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.QueryPlan;
import com.ontoiq.trace.TraceContext;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static com.ontoiq.ontology.reasoning.ReasoningSupport.constraintOfHost;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.formatDecimal;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.formatNumber;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.hostOfInstance;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.reachableEventClasses;

/**
 * 数值与值域约束解析器（VALUE_RANGE）：
 * 完成比较条件就近绑定度量属性，并基于医学检验指标正常值与可信区间进行校验与预警。
 */
public class ValueConstraintAttacher {

    private static final String RULE_VALUE_RANGE = "VALUE_RANGE";

    /** 可信值域系数：下限=正常下限*0.75，上限=正常上限*10/3（如 4~6 -> 3~20） */
    private static final String CREDIBLE_LOW_FACTOR = "0.75";
    private static final String CREDIBLE_HIGH_NUMERATOR = "10";
    private static final String CREDIBLE_HIGH_DENOMINATOR = "3";

    private final OntologyModel model;

    public ValueConstraintAttacher(OntologyModel model) {
        this.model = model;
    }

    public void apply(QueryPlan plan, TraceContext.TraceStep step) {
        for (Mention compare : plan.getMentions()) {
            if (!Mention.TYPE_COMPARE.equals(compare.getType())) {
                continue;
            }
            Mention number = numberAfter(plan, compare);
            Double pendingValue = number != null ? number.getNumericValue() : null;
            MeasureTarget target = measureTarget(plan, compare, pendingValue);
            if (target == null) {
                if (number == null) {
                    plan.addWarning("比较词 " + compare.getText() + " 后未找到数字，条件忽略");
                    step.kv("值域校验", compare.getText(), "缺少数值，忽略", RULE_VALUE_RANGE);
                } else {
                    plan.addWarning("比较条件 " + compare.getText() + number.getNumericValue()
                            + " 未找到可度量的检验/属性实体");
                    step.kv("值域校验", compare.getText() + " " + formatNumber(number.getNumericValue()),
                            "未找到度量实体，忽略", RULE_VALUE_RANGE);
                }
                continue;
            }

            // 常识推理：若提问未指定具体数值（如"空腹血糖偏高"、"转氨酶超标"），根据比较符与参考范围自动绑定阈值
            if (pendingValue == null) {
                String op = compare.getCompareOperator();
                if ((">".equals(op) || ">=".equals(op)) && target.normalHigh != null) {
                    pendingValue = target.normalHigh.doubleValue();
                    target.valueNumber = pendingValue;
                    evaluateRange(target, target.normalLow, target.normalHigh);
                    step.kv("常识推理", target.instanceName + " " + compare.getText(),
                            "提问未指定具体数值，自动按医学参考上限绑定 " + formatDecimal(target.normalHigh), RULE_VALUE_RANGE);
                } else if (("<".equals(op) || "<=".equals(op)) && target.normalLow != null) {
                    pendingValue = target.normalLow.doubleValue();
                    target.valueNumber = pendingValue;
                    evaluateRange(target, target.normalLow, target.normalHigh);
                    step.kv("常识推理", target.instanceName + " " + compare.getText(),
                            "提问未指定具体数值，自动按医学参考下限绑定 " + formatDecimal(target.normalLow), RULE_VALUE_RANGE);
                } else {
                    plan.addWarning("比较词 " + compare.getText() + " 后未找到数字，条件忽略");
                    step.kv("值域校验", compare.getText(), "缺少数值，忽略", RULE_VALUE_RANGE);
                    continue;
                }
            }

            QueryPlan.Constraint constraint = constraintOfHost(plan, target.hostClassCode);
            if (constraint == null) {
                constraint = new QueryPlan.Constraint(target.instanceName, compare.getBegin());
                constraint.setHostClassCode(target.hostClassCode);
                plan.getConstraints().add(constraint);
            }
            constraint.setValueOperator(compare.getCompareOperator());
            constraint.setValueNumber(pendingValue);
            constraint.setValueColumn(target.valueColumn);
            constraint.setValueAttributeCode(target.attributeCode);
            step.kv("值域校验", target.instanceName + " " + compare.getCompareOperator() + " "
                    + formatNumber(pendingValue), target.rangeSummary, RULE_VALUE_RANGE);
            if (!target.credible) {
                plan.addWarning("数值 " + formatNumber(pendingValue) + " 超出可信区间 "
                        + target.credibleRangeText + "，单位可疑");
                step.text("数值 " + formatNumber(pendingValue) + " 超出可信区间 " + target.credibleRangeText
                        + "（正常 " + target.normalRangeText + "），疑似单位错误，已按原值生成", "warn");
            }
        }
    }

    /** 寻找比较词关联的数字提及：优先后方（传统比较词如"大于 7"），若无则取前方（后置比较词如"7以上"、"60岁以上"） */
    public static Mention numberAfter(QueryPlan plan, Mention compare) {
        Mention bestAfter = null;
        Mention bestBefore = null;
        int minDistanceAfter = Integer.MAX_VALUE;
        int minDistanceBefore = Integer.MAX_VALUE;

        for (Mention mention : plan.getMentions()) {
            if (!Mention.TYPE_NUMBER.equals(mention.getType())) {
                continue;
            }
            // 数字在比较词后方 (如: 大于 7，允许间隔 2 字符)
            if (mention.getBegin() >= compare.getEnd()) {
                int dist = mention.getBegin() - compare.getEnd();
                if (dist <= 2 && dist < minDistanceAfter) {
                    minDistanceAfter = dist;
                    bestAfter = mention;
                }
            }
            // 数字在比较词前方 (如: 7以上，允许间隔 2 字符如"岁")
            else if (mention.getEnd() <= compare.getBegin()) {
                int dist = compare.getBegin() - mention.getEnd();
                if (dist <= 2 && dist < minDistanceBefore) {
                    minDistanceBefore = dist;
                    bestBefore = mention;
                }
            }
        }
        return bestAfter != null ? bestAfter : bestBefore;
    }

    /** 度量目标：就近实体（实例或可度量事件类）-> 宿主事件类 -> decimal 属性列，同时完成值域校验 */
    private MeasureTarget measureTarget(QueryPlan plan, Mention compare, Double pendingValue) {
        Mention nearest = nearestMeasureMention(model, plan, compare);
        if (nearest == null) {
            return null;
        }
        String hostClassCode;
        String instanceName;
        if (nearest.getInstanceCode() != null) {
            OntologyModel.OntInstance instance = model.instanceByCode(nearest.getInstanceCode());
            if (instance == null) {
                return null;
            }
            hostClassCode = hostOfInstance(model, instance.getCode());
            if (hostClassCode == null) {
                // 实体自身类即事件类（如直接说 结果值）
                hostClassCode = instance.getClassCode();
            }
            instanceName = instance.getNameCn();
        } else {
            // 类级提及作度量宿主（如 检验结果值大于7）：类即事件类
            hostClassCode = nearest.getClassCode();
            OntologyModel.OntClass clazz = model.classByCode(hostClassCode);
            instanceName = clazz == null ? nearest.getText() : clazz.getNameCn();
        }
        for (OntologyModel.OntAttribute attribute : model.attributesOf(hostClassCode)) {
            if (!"decimal".equals(attribute.getDataType())) {
                continue;
            }
            OntologyModel.OntMapping mapping = model.attributeMapping(attribute.getCode());
            if (mapping == null) {
                continue;
            }
            String column = mapping.getColumnName();
            if (column == null && mapping.getValueExpr() != null) {
                column = mapping.getValueExpr().replace("{t}.", "");
            }
            if (column == null) {
                continue;
            }
            MeasureTarget target = new MeasureTarget();
            target.hostClassCode = hostClassCode;
            target.instanceName = instanceName;
            target.attributeCode = attribute.getCode();
            target.valueColumn = column;
            target.valueNumber = pendingValue;

            BigDecimal instanceLow = null;
            BigDecimal instanceHigh = null;
            if (nearest.getInstanceCode() != null) {
                OntologyModel.OntInstance instance = model.instanceByCode(nearest.getInstanceCode());
                if (instance != null && instance.hasReferenceRange()) {
                    instanceLow = instance.getRefLow();
                    instanceHigh = instance.getRefHigh();
                }
            }
            BigDecimal normalLow = instanceLow != null ? instanceLow : attribute.getValueLow();
            BigDecimal normalHigh = instanceHigh != null ? instanceHigh : attribute.getValueHigh();
            target.normalLow = normalLow;
            target.normalHigh = normalHigh;

            evaluateRange(target, normalLow, normalHigh);
            return target;
        }
        return null;
    }

    /** 比较词的度量宿主提及：实例提及与可度量事件类提及中距比较词最近者；
     *  类提及胜出时若存在同宿主的实例提及则让位（如 HbA1c检验结果值 -> HbA1c 实例） */
    public static Mention nearestMeasureMention(OntologyModel model, QueryPlan plan, Mention compare) {
        Mention nearest = null;
        for (Mention mention : plan.getMentions()) {
            if (!mention.isEntity()) {
                continue;
            }
            boolean instanceCandidate = mention.getInstanceCode() != null;
            boolean classCandidate = !instanceCandidate && isMeasureClass(model, mention.getClassCode());
            if (!instanceCandidate && !classCandidate) {
                continue;
            }
            if (nearest == null || Math.abs(mention.getBegin() - compare.getBegin())
                    < Math.abs(nearest.getBegin() - compare.getBegin())) {
                nearest = mention;
            }
        }
        if (nearest != null && nearest.getInstanceCode() == null) {
            Mention specializing = null;
            for (Mention mention : plan.getMentions()) {
                if (!mention.isEntity() || mention.getInstanceCode() == null) {
                    continue;
                }
                if (!nearest.getClassCode().equals(hostOfInstance(model, mention.getInstanceCode()))) {
                    continue;
                }
                if (specializing == null || Math.abs(mention.getBegin() - compare.getBegin())
                    < Math.abs(specializing.getBegin() - compare.getBegin())) {
                    specializing = mention;
                }
            }
            if (specializing != null) {
                nearest = specializing;
            }
        }
        return nearest;
    }

    /** 类是否可作度量宿主：锚点可达的事件类且含 decimal 属性映射 */
    public static boolean isMeasureClass(OntologyModel model, String classCode) {
        if (classCode == null || !reachableEventClasses(model).contains(classCode)) {
            return false;
        }
        for (OntologyModel.OntAttribute attribute : model.attributesOf(classCode)) {
            if ("decimal".equals(attribute.getDataType()) && model.attributeMapping(attribute.getCode()) != null) {
                return true;
            }
        }
        return false;
    }

    /** 类提及是否为某比较词的度量宿主（空闭包类的免责判定，避免误报"无法生成过滤条件"） */
    public static boolean isMeasureHostMention(OntologyModel model, QueryPlan plan, Mention mention) {
        if (!isMeasureClass(model, mention.getClassCode())) {
            return false;
        }
        for (Mention compare : plan.getMentions()) {
            if (!Mention.TYPE_COMPARE.equals(compare.getType()) || numberAfter(plan, compare) == null) {
                continue;
            }
            if (nearestMeasureMention(model, plan, compare) == mention) {
                return true;
            }
        }
        return false;
    }

    private void evaluateRange(MeasureTarget target, BigDecimal normalLow, BigDecimal normalHigh) {
        if (normalLow == null || normalHigh == null) {
            target.normalRangeText = "未配置";
            target.credibleRangeText = "未配置";
            target.rangeSummary = "属性未配置正常值区间，按原值生成";
            target.credible = true;
            return;
        }
        BigDecimal value = BigDecimal.valueOf(currentValue(target));
        BigDecimal credibleLow = normalLow.multiply(new BigDecimal(CREDIBLE_LOW_FACTOR));
        BigDecimal credibleHigh = normalHigh
                .multiply(new BigDecimal(CREDIBLE_HIGH_NUMERATOR))
                .divide(new BigDecimal(CREDIBLE_HIGH_DENOMINATOR), 2, RoundingMode.HALF_UP);
        target.normalRangeText = formatDecimal(normalLow) + "~" + formatDecimal(normalHigh);
        target.credibleRangeText = formatDecimal(credibleLow) + "~" + formatDecimal(credibleHigh);
        boolean inCredible = value.compareTo(credibleLow) >= 0 && value.compareTo(credibleHigh) <= 0;
        target.credible = inCredible;
        boolean inNormal = value.compareTo(normalLow) >= 0
                && value.compareTo(normalHigh) <= 0;
        if (!inCredible) {
            target.rangeSummary = "超出可信区间 " + target.credibleRangeText + "，单位可疑";
        } else if (inNormal) {
            target.rangeSummary = "合法（正常区间 " + target.normalRangeText + "，可信区间 " + target.credibleRangeText
                    + "）";
        } else {
            target.rangeSummary = "合法但偏离正常值（正常 " + target.normalRangeText + "，可信 "
                    + target.credibleRangeText + "）";
        }
    }

    private double currentValue(MeasureTarget target) {
        return target.valueNumber == null ? 0D : target.valueNumber.doubleValue();
    }

    /** 度量目标（值域校验结果随行） */
    private static class MeasureTarget {
        private String hostClassCode;
        private String instanceName;
        private String attributeCode;
        private String valueColumn;
        private Double valueNumber;
        private BigDecimal normalLow;
        private BigDecimal normalHigh;
        private String normalRangeText;
        private String credibleRangeText;
        private String rangeSummary;
        private boolean credible = true;
    }
}
