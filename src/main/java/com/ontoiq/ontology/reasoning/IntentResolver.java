package com.ontoiq.ontology.reasoning;

import com.ontoiq.ontology.Mention;
import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.QueryPlan;
import com.ontoiq.ontology.RelationLinker;
import com.ontoiq.trace.TraceContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.ontoiq.ontology.reasoning.ReasoningSupport.constraintOfHost;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.eventWordInQuestion;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.hasValueConstraint;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.hostOfInstance;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.reachableEventClasses;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.tableNameOf;

/**
 * 查询意图识别与目标解析器：
 * 识别 COUNT / GROUP_BY / TOP_N / AVG / LIST 意图，
 * 并解析分组列、TopN 排名列、清单展示列、年龄分段桶与枚举值附加谓词。
 */
public class IntentResolver {

    private static final String RULE_SUBCLASS = "SUBCLASS_CLOSURE";

    /** 默认 TopN（问题未给 N 时） */
    private static final long DEFAULT_TOP_N = 10L;

    /** 列举意图展示列兜底（事件类 -> 编码列 + 名称列，schema 固定列） */
    private static final Map<String, List<String>> LIST_DISPLAY_COLUMNS = Map.of(
            "CLS_DIAGNOSIS", List.of("disease_code", "disease_name"),
            "CLS_LAB_RESULT", List.of("test_code", "test_name"),
            "CLS_MEDICATION", List.of("drug_code", "drug_name"));

    /** 分组/TopN 目标属性的词面别名（属性名之外的人工别名，同 EVENT_MARKERS 惯例） */
    private static final Map<String, List<String>> ATTRIBUTE_MARKERS = Map.of(
            "ATTR_AGE", List.of("年龄", "岁数"),
            "ATTR_GENDER", List.of("性别", "男性", "女性"),
            "ATTR_INSURANCE_TYPE", List.of("医保类型", "医保", "保险类型"),
            "ATTR_REGION", List.of("地区", "区域", "常住地"),
            "ATTR_DEPT_CODE", List.of("科室"),
            "ATTR_DRUG_CODE", List.of("药品", "药种"),
            "ATTR_FREQUENCY", List.of("频次"),
            "ATTR_DISEASE_NAME", List.of("名称", "写法"),
            "ATTR_DISEASE_CODE", List.of("编码", "诊断"),
            "ATTR_IS_ABNORMAL", List.of("异常"));

    /** 年龄分段桶别名（值域分段知识口径：青年 <45 / 中年 45-59 / 老年 >=60） */
    private static final String AGE_BUCKET_ALIAS = "bucket";
    private static final String AGE_BUCKET_EXPRESSION = "CASE WHEN TIMESTAMPDIFF(YEAR, {a}.birth_date, CURDATE()) < 45 "
            + "THEN '青年(<45)' WHEN TIMESTAMPDIFF(YEAR, {a}.birth_date, CURDATE()) < 60 THEN '中年(45-59)' "
            + "ELSE '老年(>=60)' END";

    /** 事件表枚举列的词面值过滤：问题词 -> 列 = 值（生成为附加谓词） */
    private static final List<ValueFilter> VALUE_FILTERS = List.of(
            new ValueFilter("CLS_VISIT", "visit_type", "门诊", "门诊"),
            new ValueFilter("CLS_VISIT", "visit_type", "住院", "住院"),
            new ValueFilter("CLS_VISIT", "visit_type", "急诊", "急诊"),
            new ValueFilter("CLS_MEDICATION", "frequency", "每日一次", "qd"),
            new ValueFilter("CLS_MEDICATION", "frequency", "每日两次", "bid"),
            new ValueFilter("CLS_MEDICATION", "frequency", "每日三次", "tid"),
            new ValueFilter("CLS_MEDICATION", "frequency", "qd", "qd"),
            new ValueFilter("CLS_MEDICATION", "frequency", "bid", "bid"),
            new ValueFilter("CLS_MEDICATION", "frequency", "tid", "tid"));

    private final OntologyModel model;

    public IntentResolver(OntologyModel model) {
        this.model = model;
    }

    public void resolveIntent(QueryPlan plan, TraceContext.TraceStep step) {
        for (Mention mention : plan.getMentions()) {
            if (!Mention.TYPE_INTENT.equals(mention.getType())) {
                continue;
            }
            if (Mention.INTENT_COUNT.equals(mention.getIntentKind())) {
                continue;
            }
            if (Mention.INTENT_COUNT.equals(plan.getIntent())) {
                plan.setIntent(mention.getIntentKind());
                step.kv("意图识别", mention.getText(), intentLabel(mention.getIntentKind()), "意图词典");
            }
        }
        for (Mention mention : plan.getMentions()) {
            if (!Mention.TYPE_NUMBER.equals(mention.getType()) || plan.getQuestion() == null) {
                continue;
            }
            int begin = mention.getBegin().intValue();
            if (begin > 0 && plan.getQuestion().charAt(begin - 1) == '前') {
                if (Mention.INTENT_COUNT.equals(plan.getIntent()) || Mention.INTENT_GROUP.equals(plan.getIntent())) {
                    plan.setIntent(Mention.INTENT_TOP_N);
                }
                if (Mention.INTENT_TOP_N.equals(plan.getIntent())) {
                    plan.setTopN(mention.getNumericValue().longValue());
                    step.kv("意图识别", "前" + mention.getText(), "TopN（N=" + mention.getText() + "）", "意图词典");
                }
            }
        }
        if (Mention.INTENT_TOP_N.equals(plan.getIntent()) && plan.getTopN() == null) {
            plan.setTopN(DEFAULT_TOP_N);
        }
    }

    private String intentLabel(String intent) {
        switch (intent) {
            case Mention.INTENT_TOP_N: return "TopN 排名";
            case Mention.INTENT_AVG: return "均值";
            case Mention.INTENT_GROUP: return "分组计数";
            case Mention.INTENT_LIST: return "实例清单";
            case Mention.INTENT_RATIO: return "比例统计";
            default: return "计数";
        }
    }

    public void resolveIntentTargets(QueryPlan plan, TraceContext.TraceStep step) {
        String question = plan.getQuestion();
        if (question == null) {
            return;
        }
        attachValueFilters(plan, step, question);
        if (Mention.INTENT_GROUP.equals(plan.getIntent())) {
            resolveGroupColumn(plan, step, question);
        } else if (Mention.INTENT_TOP_N.equals(plan.getIntent()) && !hasValueConstraint(plan)) {
            resolveTopNByCount(plan, step, question);
        } else if (Mention.INTENT_AVG.equals(plan.getIntent())) {
            resolveAvgTarget(plan, step, question);
        } else if (Mention.INTENT_LIST.equals(plan.getIntent())) {
            resolveListTarget(plan, step);
        } else if (Mention.INTENT_RATIO.equals(plan.getIntent())) {
            resolveRatioTarget(plan, step, question);
        } else if (Mention.INTENT_COUNT.equals(plan.getIntent())) {
            resolveRecordCount(plan, step, question);
        }
    }

    private void resolveRatioTarget(QueryPlan plan, TraceContext.TraceStep step, String question) {
        if (plan.getConstraints().isEmpty()) {
            step.text("比例意图无任何约束条件", "warn");
            return;
        }
        int midIdx = question.indexOf("中");
        List<QueryPlan.Constraint> denominator = new ArrayList<>();
        List<QueryPlan.Constraint> numerator = new ArrayList<>();

        if (midIdx > 0) {
            for (QueryPlan.Constraint c : plan.getConstraints()) {
                if (c.getOrderKey() < midIdx) {
                    denominator.add(c);
                } else {
                    numerator.add(c);
                }
            }
        }

        if (numerator.isEmpty() && plan.getConstraints().size() >= 2) {
            denominator.clear();
            numerator.clear();
            denominator.add(plan.getConstraints().get(0));
            for (int i = 1; i < plan.getConstraints().size(); i++) {
                numerator.add(plan.getConstraints().get(i));
            }
        } else if (numerator.isEmpty() && plan.getConstraints().size() == 1) {
            numerator.add(plan.getConstraints().get(0));
        }

        plan.getRatioTarget().getDenominatorConstraints().addAll(denominator);
        plan.getRatioTarget().getNumeratorConstraints().addAll(numerator);

        String denDesc = denominator.isEmpty() ? "全体患者"
                : denominator.stream().map(QueryPlan.Constraint::getTriggerText).collect(java.util.stream.Collectors.joining("+"));
        String numDesc = numerator.stream().map(QueryPlan.Constraint::getTriggerText).collect(java.util.stream.Collectors.joining("+"));

        plan.getRatioTarget().setDescription(numDesc + " / " + denDesc);
        step.kv("比例解析", numDesc + " 在 " + denDesc + " 中的占比",
                "分子 " + numerator.size() + " 个约束，分母 " + denominator.size() + " 个约束", "比例语法模式");
    }

    private void resolveListTarget(QueryPlan plan, TraceContext.TraceStep step) {
        QueryPlan.Constraint target = null;
        for (QueryPlan.Constraint constraint : plan.getConstraints()) {
            if (constraint.isFromClassMention()
                    && !RelationLinker.ANCHOR_CLASS.equals(constraint.getHostClassCode())) {
                target = constraint;
            }
        }
        if (target == null) {
            plan.addWarning("列举意图未识别到目标类（如 药品/诊断），无法生成清单");
            step.text("未找到类级提及作为列举目标", "warn");
            return;
        }
        List<String> columns = LIST_DISPLAY_COLUMNS.get(target.getHostClassCode());
        if (columns == null) {
            plan.addWarning("列举目标类 " + target.getHostClassCode() + " 未配置展示列，无法生成清单");
            step.text("类 " + target.getHostClassCode() + " 缺少展示列映射，无法生成清单", "warn");
            return;
        }
        List<String> allCodes = hostInstanceCodes(target.getHostClassCode());
        boolean selective = !target.getInstanceCodes().containsAll(allCodes);
        if (!selective) {
            target.getInstanceCodes().clear();
        }
        if (!target.getInstanceCodes().isEmpty() || target.hasTime() || target.hasValue()
                || !target.getExtraPredicates().isEmpty()) {
            plan.setListRowConstraint(target);
        }
        plan.setListHostClassCode(target.getHostClassCode());
        plan.setListColumns(columns);
        plan.getConstraints().remove(target);
        step.kv("列举目标", target.getTriggerText(),
                tableNameOf(model, target.getHostClassCode()) + "." + String.join("/", columns)
                        + (selective ? "（闭包 " + target.getInstanceCodes().size() + " 例作行过滤）"
                                : "（闭包覆盖全量 " + allCodes.size() + " 例，免行过滤）"),
                RULE_SUBCLASS);
    }

    private List<String> hostInstanceCodes(String hostClassCode) {
        List<String> codes = new ArrayList<>();
        for (OntologyModel.OntInstance instance : model.allInstances()) {
            if (hostClassCode.equals(hostOfInstance(model, instance.getCode())) && !codes.contains(instance.getCode())) {
                codes.add(instance.getCode());
            }
        }
        return codes;
    }

    private void resolveGroupColumn(QueryPlan plan, TraceContext.TraceStep step, String question) {
        if (resolveAgeBucketGroup(plan, step, question)) {
            return;
        }
        for (OntologyModel.OntAttribute attribute : model.attributesOf(RelationLinker.ANCHOR_CLASS)) {
            String column = mappedColumn(attribute);
            if (column == null) {
                continue;
            }
            String matchedWord = attributeWordInQuestion(attribute, question);
            if (matchedWord == null) {
                continue;
            }
            plan.setGroupColumn(column);
            plan.setGroupAttributeCode(attribute.getCode());
            step.kv("分组属性", matchedWord, tableNameOf(model, RelationLinker.ANCHOR_CLASS) + "." + column,
                    "属性映射");
            return;
        }
        for (String eventClassCode : focusedEventClasses(plan, question)) {
            for (OntologyModel.OntAttribute attribute : model.attributesOf(eventClassCode)) {
                String column = mappedColumn(attribute);
                if (column == null) {
                    continue;
                }
                String matchedWord = attributeWordInQuestion(attribute, question);
                if (matchedWord == null) {
                    continue;
                }
                plan.setGroupColumn(column);
                plan.setGroupAttributeCode(attribute.getCode());
                plan.setGroupHostClassCode(eventClassCode);
                step.kv("分组属性", matchedWord, tableNameOf(model, eventClassCode) + "." + column + "（按记录数）",
                        "属性映射");
                return;
            }
        }
        step.text("未解析到分组属性，按缺省列 region 分组", "warn");
    }

    private boolean resolveAgeBucketGroup(QueryPlan plan, TraceContext.TraceStep step, String question) {
        boolean byAgeWord = question.contains("年龄");
        boolean byBucketWords = question.contains("青年") && question.contains("老年");
        if (!byAgeWord && !byBucketWords) {
            return false;
        }
        plan.setGroupColumn(AGE_BUCKET_ALIAS);
        plan.setGroupExpression(AGE_BUCKET_EXPRESSION);
        step.kv("值域分段", "年龄", "青年(<45) / 中年(45-59) / 老年(>=60)", "值域分段知识");
        return true;
    }

    private void resolveAvgTarget(QueryPlan plan, TraceContext.TraceStep step, String question) {
        // 1. 优先从 NER 识别出的属性 Mention 中寻找数值度量属性
        OntologyModel.OntAttribute targetAttr = null;
        String matchedWord = null;

        for (Mention mention : plan.getMentions()) {
            if (mention.isAttribute() && mention.getAttributeCode() != null) {
                OntologyModel.OntAttribute attr = model.attributeByCode(mention.getAttributeCode());
                if (attr != null && "decimal".equals(attr.getDataType())) {
                    targetAttr = attr;
                    matchedWord = mention.getText();
                    break;
                }
            }
        }

        // 2. 若未从 NER 中获取，按属性名称与别名扫描（优先锚类属性，如 CLS_PERSON 的 ATTR_AGE）
        if (targetAttr == null) {
            for (OntologyModel.OntAttribute attr : model.attributesOf(RelationLinker.ANCHOR_CLASS)) {
                if (!"decimal".equals(attr.getDataType())) {
                    continue;
                }
                String word = attributeWordInQuestion(attr, question);
                if (word != null) {
                    targetAttr = attr;
                    matchedWord = word;
                    break;
                }
            }
        }

        // 3. 兜底扫描全本体数值属性
        if (targetAttr == null) {
            for (OntologyModel.OntAttribute attr : model.allAttributes()) {
                if (!"decimal".equals(attr.getDataType())) {
                    continue;
                }
                String word = attributeWordInQuestion(attr, question);
                if (word != null) {
                    targetAttr = attr;
                    matchedWord = word;
                    break;
                }
            }
        }

        if (targetAttr != null) {
            OntologyModel.OntMapping mapping = model.attributeMapping(targetAttr.getCode());
            if (mapping != null) {
                plan.setAvgAttributeCode(targetAttr.getCode());
                plan.setAvgHostClassCode(targetAttr.getClassCode());
                plan.setAvgColumnName(mapping.getColumnName());
                plan.setAvgExpression(mapping.getValueExpr());
                boolean onAnchor = RelationLinker.ANCHOR_CLASS.equals(targetAttr.getClassCode());
                plan.setAvgOnAnchor(onAnchor);
                step.kv("均值属性", matchedWord != null ? matchedWord : targetAttr.getNameCn(),
                        tableNameOf(model, targetAttr.getClassCode()) + "."
                                + (mapping.getColumnName() != null ? mapping.getColumnName() : targetAttr.getCode())
                                + "（" + targetAttr.getNameCn() + "）",
                        "属性映射");
                return;
            }
        }

        step.text("均值目标：由度量事件约束自动推导（或无度量属性）", "info");
    }

    private void resolveRecordCount(QueryPlan plan, TraceContext.TraceStep step, String question) {
        if (!question.contains("条") && !question.contains("人次")) {
            return;
        }
        List<String> focused = focusedEventClasses(plan, question);
        if (focused.size() != 1) {
            return;
        }
        String eventClassCode = focused.get(0);
        plan.setRecordCountClassCode(eventClassCode);
        OntologyModel.OntClass eventClass = model.classByCode(eventClassCode);
        step.kv("计数对象", "记录数", tableNameOf(model, eventClassCode) + " 行数（"
                + (eventClass == null ? eventClassCode : eventClass.getNameCn()) + "）", "事件类聚焦");
    }

    private void resolveTopNByCount(QueryPlan plan, TraceContext.TraceStep step, String question) {
        for (String eventClassCode : focusedEventClasses(plan, question)) {
            for (OntologyModel.OntAttribute attribute : model.attributesOf(eventClassCode)) {
                String column = mappedColumn(attribute);
                if (column == null) {
                    continue;
                }
                String matchedWord = attributeWordInQuestion(attribute, question);
                if (matchedWord == null) {
                    continue;
                }
                plan.setTopNGroupClassCode(eventClassCode);
                plan.setTopNGroupColumn(column);
                step.kv("TopN 分组", matchedWord, tableNameOf(model, eventClassCode) + "." + column + " 按计数排名",
                        "属性映射");
                return;
            }
        }
    }

    private void attachValueFilters(QueryPlan plan, TraceContext.TraceStep step, String question) {
        for (ValueFilter filter : VALUE_FILTERS) {
            if (!question.contains(filter.word)) {
                continue;
            }
            QueryPlan.Constraint constraint = constraintOfHost(plan, filter.classCode);
            if (constraint == null) {
                constraint = new QueryPlan.Constraint(filter.word, Integer.valueOf(question.indexOf(filter.word)));
                constraint.setHostClassCode(filter.classCode);
                plan.getConstraints().add(constraint);
            }
            String predicate = "{t}." + filter.column + " = '" + filter.value + "'";
            if (constraint.getExtraPredicates().contains(predicate)) {
                continue;
            }
            constraint.getExtraPredicates().add(predicate);
            step.kv("值过滤", filter.word, tableNameOf(model, filter.classCode) + "." + filter.column + " = '"
                    + filter.value + "'", "枚举值词典");
        }
    }

    private String mappedColumn(OntologyModel.OntAttribute attribute) {
        OntologyModel.OntMapping mapping = model.attributeMapping(attribute.getCode());
        if (mapping == null) {
            return null;
        }
        String valueExpr = mapping.getValueExpr();
        boolean plainColumnExpr = valueExpr == null || valueExpr.matches("\\{t}\\.\\w+");
        if (mapping.getColumnName() != null && plainColumnExpr) {
            return mapping.getColumnName();
        }
        if (plainColumnExpr && valueExpr != null) {
            return valueExpr.replace("{t}.", "");
        }
        return null;
    }

    private String attributeWordInQuestion(OntologyModel.OntAttribute attribute, String question) {
        if (attribute.getNameCn() != null && question.contains(attribute.getNameCn())) {
            return attribute.getNameCn();
        }
        for (String marker : ATTRIBUTE_MARKERS.getOrDefault(attribute.getCode(), List.of())) {
            if (question.contains(marker)) {
                return marker;
            }
        }
        return null;
    }

    private List<String> focusedEventClasses(QueryPlan plan, String question) {
        List<String> focused = new ArrayList<>();
        for (String eventClassCode : reachableEventClasses(model)) {
            boolean inConstraints = false;
            for (QueryPlan.Constraint constraint : plan.getConstraints()) {
                if (eventClassCode.equals(constraint.getHostClassCode())) {
                    inConstraints = true;
                    break;
                }
            }
            if (inConstraints || eventWordInQuestion(model, eventClassCode, question)) {
                if (!focused.contains(eventClassCode)) {
                    focused.add(eventClassCode);
                }
            }
        }
        return focused;
    }

    /** 枚举值过滤条目：事件类 + 列 + 问题词面 + 列值 */
    private static final class ValueFilter {
        private final String classCode;
        private final String column;
        private final String word;
        private final String value;

        ValueFilter(String classCode, String column, String word, String value) {
            this.classCode = classCode;
            this.column = column;
            this.word = word;
            this.value = value;
        }
    }
}
