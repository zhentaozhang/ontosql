package com.ontoiq.ontology;

import java.util.ArrayList;
import java.util.List;

/**
 * 本体管线中间计划：NER 提及 -> 关系边 -> 推理后的约束集 + 意图。
 * 由 RelationLinker / ReasoningService 填充，PathPlanner / PathToSqlBuilder 消费。
 */
public class QueryPlan {

    private String question;
    private String intent = Mention.INTENT_COUNT;
    private final GroupTarget groupTarget = new GroupTarget();
    private final TopNTarget topNTarget = new TopNTarget();
    private final ListTarget listTarget = new ListTarget();
    private final RecordCountTarget recordCountTarget = new RecordCountTarget();
    private final RatioTarget ratioTarget = new RatioTarget();
    private final AvgTarget avgTarget = new AvgTarget();
    private Integer ambiguityCount = Integer.valueOf(0);
    private final List<Mention> mentions = new ArrayList<>();
    private final List<RelationEdge> edges = new ArrayList<>();
    private final List<Constraint> constraints = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }

    public GroupTarget getGroupTarget() { return groupTarget; }
    public TopNTarget getTopNTarget() { return topNTarget; }
    public ListTarget getListTarget() { return listTarget; }
    public RecordCountTarget getRecordCountTarget() { return recordCountTarget; }
    public RatioTarget getRatioTarget() { return ratioTarget; }
    public AvgTarget getAvgTarget() { return avgTarget; }

    public String getAvgAttributeCode() { return avgTarget.getAttributeCode(); }
    public void setAvgAttributeCode(String code) { avgTarget.setAttributeCode(code); }
    public String getAvgExpression() { return avgTarget.getExpression(); }
    public void setAvgExpression(String expr) { avgTarget.setExpression(expr); }
    public String getAvgColumnName() { return avgTarget.getColumnName(); }
    public void setAvgColumnName(String name) { avgTarget.setColumnName(name); }
    public String getAvgHostClassCode() { return avgTarget.getHostClassCode(); }
    public void setAvgHostClassCode(String host) { avgTarget.setHostClassCode(host); }
    public boolean isAvgOnAnchor() { return avgTarget.isOnAnchor(); }
    public void setAvgOnAnchor(boolean onAnchor) { avgTarget.setOnAnchor(onAnchor); }

    public Long getTopN() { return topNTarget.getLimit(); }
    public void setTopN(Long topN) { topNTarget.setLimit(topN); }
    public String getGroupColumn() { return groupTarget.getColumn(); }
    public void setGroupColumn(String groupColumn) { groupTarget.setColumn(groupColumn); }
    public String getGroupAttributeCode() { return groupTarget.getAttributeCode(); }
    public void setGroupAttributeCode(String groupAttributeCode) { groupTarget.setAttributeCode(groupAttributeCode); }
    public String getGroupHostClassCode() { return groupTarget.getHostClassCode(); }
    public void setGroupHostClassCode(String groupHostClassCode) { groupTarget.setHostClassCode(groupHostClassCode); }
    public String getGroupExpression() { return groupTarget.getExpression(); }
    public void setGroupExpression(String groupExpression) { groupTarget.setExpression(groupExpression); }
    public String getRecordCountClassCode() { return recordCountTarget.getHostClassCode(); }
    public void setRecordCountClassCode(String recordCountClassCode) { recordCountTarget.setHostClassCode(recordCountClassCode); }
    public String getTopNGroupClassCode() { return topNTarget.getGroupClassCode(); }
    public void setTopNGroupClassCode(String topNGroupClassCode) { topNTarget.setGroupClassCode(topNGroupClassCode); }
    public String getTopNGroupColumn() { return topNTarget.getGroupColumn(); }
    public void setTopNGroupColumn(String topNGroupColumn) { topNTarget.setGroupColumn(topNGroupColumn); }
    public String getListHostClassCode() { return listTarget.getHostClassCode(); }
    public void setListHostClassCode(String listHostClassCode) { listTarget.setHostClassCode(listHostClassCode); }
    public List<String> getListColumns() { return listTarget.getColumns(); }
    public void setListColumns(List<String> listColumns) { listTarget.setColumns(listColumns); }
    public Constraint getListRowConstraint() { return listTarget.getRowConstraint(); }
    public void setListRowConstraint(Constraint listRowConstraint) { listTarget.setRowConstraint(listRowConstraint); }
    public Integer getAmbiguityCount() { return ambiguityCount; }
    public void setAmbiguityCount(Integer ambiguityCount) { this.ambiguityCount = ambiguityCount; }
    public List<Mention> getMentions() { return mentions; }
    public List<RelationEdge> getEdges() { return edges; }
    public List<Constraint> getConstraints() { return constraints; }
    public List<String> getWarnings() { return warnings; }

    public void addWarning(String warning) {
        warnings.add(warning);
    }

    @Override
    public String toString() {
        return "QueryPlan{intent='" + intent + "', mentions=" + mentions.size() + ", constraints="
                + constraints.size() + ", ambiguityCount=" + ambiguityCount + '}';
    }

    /**
     * 关系边：实体所在类经语义/数据关系挂到的事件链。
     */
    public static class RelationEdge {
        private final String relationCode;
        private final String relationName;
        private final String fromClassCode;
        private final String fromClassName;
        private final String toClassCode;
        private final String toClassName;
        /** true=语义边（N:1，仅展示不生成 JOIN）；false=数据边（1:N，可生成 EXISTS） */
        private final boolean semantic;

        public RelationEdge(String relationCode, String relationName, String fromClassCode, String fromClassName,
                String toClassCode, String toClassName, boolean semantic) {
            this.relationCode = relationCode;
            this.relationName = relationName;
            this.fromClassCode = fromClassCode;
            this.fromClassName = fromClassName;
            this.toClassCode = toClassCode;
            this.toClassName = toClassName;
            this.semantic = semantic;
        }

        public String getRelationCode() { return relationCode; }
        public String getRelationName() { return relationName; }
        public String getFromClassCode() { return fromClassCode; }
        public String getFromClassName() { return fromClassName; }
        public String getToClassCode() { return toClassCode; }
        public String getToClassName() { return toClassName; }
        public boolean isSemantic() { return semantic; }

        @Override
        public String toString() {
            return "RelationEdge{" + fromClassCode + " -" + relationCode + "-> " + toClassCode
                    + (semantic ? " (semantic)" : "") + "}";
        }
    }

    /**
     * 约束：一个 EXISTS 子查询的语义内容（实例过滤 + 可选时间挂靠 + 可选数值比较）。
     */
    public static class Constraint {
        /** 展示用触发词（如 2型糖尿病 / HbA1c / 近一个月） */
        private final String triggerText;
        /** 排序键：触发提及在问题中的起始位置（别名 t0/t1/t2 按此编号） */
        private final Integer orderKey;
        /** 最近一次并入本约束的提及结束位置（判断两次提及之间是否由「或」连接） */
        private Integer lastMentionEnd;
        /** 实例编码（类级闭包展开后可能多个，生成 OR 谓词） */
        private final List<String> instanceCodes = new ArrayList<>();
        /** 实例宿主事件类（由实例映射表反查） */
        private String hostClassCode;
        /** 否定约束：提及前有「不含/排除/除外」等否定词，实例谓词取 NOT */
        private boolean negative;
        /** 来源为类级提及（子类闭包展开），列举意图据此遴选清单目标 */
        private boolean fromClassMention;
        /** 时间挂靠：天数与日期列 */
        private Integer timeDays;
        private String dateColumn;
        private String timeText;
        /** 数值比较：运算符 / 数值 / 列 / 属性编码 */
        private String valueOperator;
        private Double valueNumber;
        private String valueColumn;
        private String valueAttributeCode;
        /** 附加谓词模板（含 {t} 占位符，如 "{t}.visit_type = '住院'"），由值过滤规则写入 */
        private final List<String> extraPredicates = new ArrayList<>();

        public Constraint(String triggerText, Integer orderKey) {
            this.triggerText = triggerText;
            this.orderKey = orderKey;
        }

        public String getTriggerText() { return triggerText; }
        public Integer getOrderKey() { return orderKey; }
        public Integer getLastMentionEnd() { return lastMentionEnd; }
        public void setLastMentionEnd(Integer lastMentionEnd) { this.lastMentionEnd = lastMentionEnd; }
        public List<String> getInstanceCodes() { return instanceCodes; }
        public String getHostClassCode() { return hostClassCode; }
        public void setHostClassCode(String hostClassCode) { this.hostClassCode = hostClassCode; }
        public boolean isNegative() { return negative; }
        public void setNegative(boolean negative) { this.negative = negative; }
        public boolean isFromClassMention() { return fromClassMention; }
        public void setFromClassMention(boolean fromClassMention) { this.fromClassMention = fromClassMention; }
        public Integer getTimeDays() { return timeDays; }
        public void setTimeDays(Integer timeDays) { this.timeDays = timeDays; }
        public String getDateColumn() { return dateColumn; }
        public void setDateColumn(String dateColumn) { this.dateColumn = dateColumn; }
        public String getTimeText() { return timeText; }
        public void setTimeText(String timeText) { this.timeText = timeText; }
        public String getValueOperator() { return valueOperator; }
        public void setValueOperator(String valueOperator) { this.valueOperator = valueOperator; }
        public Double getValueNumber() { return valueNumber; }
        public void setValueNumber(Double valueNumber) { this.valueNumber = valueNumber; }
        public String getValueColumn() { return valueColumn; }
        public void setValueColumn(String valueColumn) { this.valueColumn = valueColumn; }
        public String getValueAttributeCode() { return valueAttributeCode; }
        public void setValueAttributeCode(String valueAttributeCode) { this.valueAttributeCode = valueAttributeCode; }
        public List<String> getExtraPredicates() { return extraPredicates; }

        public boolean hasTime() { return timeDays != null && dateColumn != null; }
        public boolean hasValue() { return valueOperator != null && valueColumn != null && valueNumber != null; }

        @Override
        public String toString() {
            return "Constraint{trigger='" + triggerText + "', instances=" + instanceCodes + ", host="
                    + hostClassCode + ", timeDays=" + timeDays + ", dateColumn='" + dateColumn + "'}";
        }
    }

    /** 分组意图目标结构 */
    public static class GroupTarget {
        private String column;
        private String attributeCode;
        private String hostClassCode;
        private String expression;

        public String getColumn() { return column; }
        public void setColumn(String column) { this.column = column; }
        public String getAttributeCode() { return attributeCode; }
        public void setAttributeCode(String attributeCode) { this.attributeCode = attributeCode; }
        public String getHostClassCode() { return hostClassCode; }
        public void setHostClassCode(String hostClassCode) { this.hostClassCode = hostClassCode; }
        public String getExpression() { return expression; }
        public void setExpression(String expression) { this.expression = expression; }
    }

    /** TopN 意图目标结构 */
    public static class TopNTarget {
        private Long limit;
        private String groupClassCode;
        private String groupColumn;

        public Long getLimit() { return limit; }
        public void setLimit(Long limit) { this.limit = limit; }
        public String getGroupClassCode() { return groupClassCode; }
        public void setGroupClassCode(String groupClassCode) { this.groupClassCode = groupClassCode; }
        public String getGroupColumn() { return groupColumn; }
        public void setGroupColumn(String groupColumn) { this.groupColumn = groupColumn; }
    }

    /** 实例清单意图目标结构 */
    public static class ListTarget {
        private String hostClassCode;
        private List<String> columns;
        private Constraint rowConstraint;

        public String getHostClassCode() { return hostClassCode; }
        public void setHostClassCode(String hostClassCode) { this.hostClassCode = hostClassCode; }
        public List<String> getColumns() { return columns; }
        public void setColumns(List<String> columns) { this.columns = columns; }
        public Constraint getRowConstraint() { return rowConstraint; }
        public void setRowConstraint(Constraint rowConstraint) { this.rowConstraint = rowConstraint; }
    }

    /** 记录数意图目标结构 */
    public static class RecordCountTarget {
        private String hostClassCode;

        public String getHostClassCode() { return hostClassCode; }
        public void setHostClassCode(String hostClassCode) { this.hostClassCode = hostClassCode; }
    }

    /** 比例意图目标结构：包含分子约束集合与分母（基准人群）约束集合 */
    public static class RatioTarget {
        private final List<Constraint> numeratorConstraints = new ArrayList<>();
        private final List<Constraint> denominatorConstraints = new ArrayList<>();
        private String description;

        public List<Constraint> getNumeratorConstraints() { return numeratorConstraints; }
        public List<Constraint> getDenominatorConstraints() { return denominatorConstraints; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
    }

    /** 均值意图目标结构 */
    public static class AvgTarget {
        private String attributeCode;
        private String expression;
        private String columnName;
        private String hostClassCode;
        private boolean onAnchor;

        public String getAttributeCode() { return attributeCode; }
        public void setAttributeCode(String attributeCode) { this.attributeCode = attributeCode; }
        public String getExpression() { return expression; }
        public void setExpression(String expression) { this.expression = expression; }
        public String getColumnName() { return columnName; }
        public void setColumnName(String columnName) { this.columnName = columnName; }
        public String getHostClassCode() { return hostClassCode; }
        public void setHostClassCode(String hostClassCode) { this.hostClassCode = hostClassCode; }
        public boolean isOnAnchor() { return onAnchor; }
        public void setOnAnchor(boolean onAnchor) { this.onAnchor = onAnchor; }
    }
}
