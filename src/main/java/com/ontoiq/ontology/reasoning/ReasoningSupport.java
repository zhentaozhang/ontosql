package com.ontoiq.ontology.reasoning;

import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.QueryPlan;
import com.ontoiq.ontology.RelationLinker;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 本体推理公共支撑工具：宿主映射反查、事件类可达性、数值展示与公共常量。
 */
public final class ReasoningSupport {

    private ReasoningSupport() {
    }

    /** 事件类就近匹配的补充词面（关系名/类名之外的人工别名） */
    public static final Map<String, List<String>> EVENT_MARKERS = Map.of(
            "CLS_DIAGNOSIS", List.of("诊断", "确诊"),
            "CLS_LAB_RESULT", List.of("检验", "化验", "检查"),
            "CLS_MEDICATION", List.of("用药", "开药", "开了", "处方", "服用", "药物", "使用"),
            "CLS_VISIT", List.of("就诊", "看病", "门诊", "住院"));

    /** 无 date 属性映射时的事件表日期列兜底（schema 固定列） */
    public static final Map<String, String> DATE_COLUMN_FALLBACK = Map.of(
            "CLS_DIAGNOSIS", "diagnosis_date",
            "CLS_LAB_RESULT", "test_date",
            "CLS_MEDICATION", "prescribe_date",
            "CLS_VISIT", "visit_date");

    /** 宿主事件类：实例映射表名 -> 类映射反查 */
    public static String hostOfInstance(OntologyModel model, String instanceCode) {
        OntologyModel.OntMapping mapping = model.instanceMapping(instanceCode);
        if (mapping == null || mapping.getTableName() == null) {
            return null;
        }
        OntologyModel.OntClass host = model.classOfTable(mapping.getTableName());
        return host == null ? null : host.getCode();
    }

    public static String tableNameOf(OntologyModel model, String classCode) {
        OntologyModel.OntMapping mapping = model.classMapping(classCode);
        return mapping == null ? null : mapping.getTableName();
    }

    public static QueryPlan.Constraint constraintOfHost(QueryPlan plan, String hostClassCode) {
        for (QueryPlan.Constraint constraint : plan.getConstraints()) {
            if (hostClassCode.equals(constraint.getHostClassCode())) {
                return constraint;
            }
        }
        return null;
    }

    /** 查找指定宿主事件类中，与时间词在问题中最邻近的约束（优先匹配尚未绑定时间窗的约束） */
    public static QueryPlan.Constraint nearestConstraintOfHost(QueryPlan plan, String hostClassCode, int timeBegin) {
        QueryPlan.Constraint bestUnbound = null;
        int minDistanceUnbound = Integer.MAX_VALUE;
        QueryPlan.Constraint bestAny = null;
        int minDistanceAny = Integer.MAX_VALUE;

        for (QueryPlan.Constraint constraint : plan.getConstraints()) {
            if (!hostClassCode.equals(constraint.getHostClassCode())) {
                continue;
            }
            int orderKey = constraint.getOrderKey() == null ? 0 : constraint.getOrderKey().intValue();
            int distance = Math.abs(orderKey - timeBegin);
            if (bestAny == null || distance < minDistanceAny) {
                minDistanceAny = distance;
                bestAny = constraint;
            }
            if (!constraint.hasTime() && (bestUnbound == null || distance < minDistanceUnbound)) {
                minDistanceUnbound = distance;
                bestUnbound = constraint;
            }
        }
        return bestUnbound != null ? bestUnbound : bestAny;
    }

    /** 锚点经数据关系可达的事件类 */
    public static List<String> reachableEventClasses(OntologyModel model) {
        List<String> eventClasses = new ArrayList<>();
        for (OntologyModel.OntRelation relation : model.relationsFrom(RelationLinker.ANCHOR_CLASS)) {
            if (model.relationMapping(relation.getCode()) == null) {
                continue;
            }
            if (!eventClasses.contains(relation.getRangeClassCode())) {
                eventClasses.add(relation.getRangeClassCode());
            }
        }
        return eventClasses;
    }

    public static String resolveDateColumn(OntologyModel model, String eventClassCode) {
        for (OntologyModel.OntAttribute attribute : model.attributesOf(eventClassCode)) {
            if (!"date".equals(attribute.getDataType())) {
                continue;
            }
            OntologyModel.OntMapping mapping = model.attributeMapping(attribute.getCode());
            if (mapping != null && mapping.getColumnName() != null) {
                return mapping.getColumnName();
            }
        }
        return DATE_COLUMN_FALLBACK.get(eventClassCode);
    }

    public static String dateColumnOf(OntologyModel model, String eventClassCode) {
        String column = resolveDateColumn(model, eventClassCode);
        return column == null ? "?" : column;
    }

    public static boolean eventWordInQuestion(OntologyModel model, String eventClassCode, String question) {
        OntologyModel.OntClass eventClass = model.classByCode(eventClassCode);
        if (eventClass != null && eventClass.getNameCn() != null && question.contains(eventClass.getNameCn())) {
            return true;
        }
        for (String marker : EVENT_MARKERS.getOrDefault(eventClassCode, List.of())) {
            if (question.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasValueConstraint(QueryPlan plan) {
        for (QueryPlan.Constraint constraint : plan.getConstraints()) {
            if (constraint.hasValue()) {
                return true;
            }
        }
        return false;
    }

    /** 数值展示：7.0 -> 7，7.5 -> 7.5 */
    public static String formatNumber(Double value) {
        if (value == null) {
            return "";
        }
        return BigDecimal.valueOf(value.doubleValue()).stripTrailingZeros().toPlainString();
    }

    public static String formatDecimal(BigDecimal value) {
        if (value == null) {
            return "";
        }
        return value.stripTrailingZeros().toPlainString();
    }
}
