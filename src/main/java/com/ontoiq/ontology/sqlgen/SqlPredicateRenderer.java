package com.ontoiq.ontology.sqlgen;

import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.PathPlanner;
import com.ontoiq.ontology.QueryPlan;
import com.ontoiq.ontology.ReasoningService;

import java.util.ArrayList;
import java.util.List;

/**
 * SQL 生成公共谓词与 EXISTS 渲染器：
 * 集中管理约束谓词替换、多跳路径嵌套 EXISTS、患者队列 EXISTS 与度量列推导。
 */
public class SqlPredicateRenderer {

    public static final String ANCHOR_ALIAS = "p";
    public static final String COUNT_COLUMN = "patient_count";
    public static final String COUNT_ALIAS = "cnt";
    public static final int EXISTS_INNER_INDENT = 14;
    public static final int EXISTS_PREDICATE_INDENT = 16;
    public static final String DEFAULT_GROUP_COLUMN = "region";
    public static final long DEFAULT_LIMIT = 10L;

    private final OntologyModel model;
    private final SqlDialect dialect;

    public SqlPredicateRenderer(OntologyModel model) {
        this(model, new MysqlDialect());
    }

    public SqlPredicateRenderer(OntologyModel model, SqlDialect dialect) {
        this.model = model;
        this.dialect = dialect != null ? dialect : new MysqlDialect();
    }

    public OntologyModel getModel() {
        return model;
    }

    public SqlDialect getDialect() {
        return dialect;
    }

    /**
     * 组装 WHERE：普通约束为 EXISTS 块；joinedSegment（TopN/均值主表）为 JOIN 后的顶层谓词；
     * 锚类直挂约束直接写锚别名谓词。无任何条件时不输出 WHERE。
     */
    public void appendWhereClauses(StringBuilder sql, PathPlanner.PathPlan paths,
            PathPlanner.PathSegment joinedSegment) {
        List<String> pieces = new ArrayList<>();
        for (PathPlanner.PathSegment segment : paths.getSegments()) {
            if (joinedSegment == segment) {
                List<String> predicates = predicatesOf(segment);
                if (!predicates.isEmpty()) {
                    pieces.add(String.join("\n  AND ", predicates));
                }
                continue;
            }
            if (ANCHOR_ALIAS.equals(segment.getAlias())) {
                List<String> predicates = predicatesOf(segment);
                if (!predicates.isEmpty()) {
                    pieces.add(String.join("\n  AND ", predicates));
                }
                continue;
            }
            pieces.add(existsBlock(segment));
        }
        if (pieces.isEmpty()) {
            return;
        }
        boolean first = true;
        for (String piece : pieces) {
            if (first) {
                sql.append('\n').append("WHERE ").append(piece);
                first = false;
            } else {
                sql.append('\n').append("  AND ").append(piece);
            }
        }
    }

    /** 单约束 EXISTS 块（多跳路径嵌套 EXISTS，每跳 {t}=本跳别名、{a}=上一跳别名） */
    public String existsBlock(PathPlanner.PathSegment segment) {
        return existsBlock(segment, segment.getHops().size() - 1, segment.getAlias());
    }

    public String existsBlock(PathPlanner.PathSegment segment, int hopIndex, String alias) {
        PathPlanner.PathHop hop = segment.getHops().get(hopIndex);
        String previousAlias = hopIndex == 0 ? ANCHOR_ALIAS : segment.getAlias() + "_" + (hopIndex - 1);
        String join = substitute(hop.getJoinCondition(), alias, previousAlias);
        StringBuilder block = new StringBuilder();
        block.append("EXISTS (SELECT 1 FROM ").append(hop.getTableName()).append(' ').append(alias).append('\n');
        block.append(" ".repeat(EXISTS_INNER_INDENT)).append("WHERE ").append(join);
        if (hopIndex == segment.getHops().size() - 1) {
            for (String predicate : predicatesOf(segment)) {
                block.append('\n').append(" ".repeat(EXISTS_PREDICATE_INDENT)).append("AND ").append(predicate);
            }
        } else {
            String nested = existsBlock(segment, hopIndex + 1, segment.getAlias() + "_" + (hopIndex + 1));
            block.append('\n').append(" ".repeat(EXISTS_PREDICATE_INDENT)).append("AND ").append(nested);
        }
        block.append(')');
        return block.toString();
    }

    /** 患者锚 EXISTS 包裹：清单主表行归属的患者满足其余约束段 */
    public String anchorExists(PathPlanner.PathPlan paths, String listAlias) {
        StringBuilder block = new StringBuilder();
        block.append("EXISTS (SELECT 1 FROM ").append(paths.getAnchorTable()).append(' ').append(ANCHOR_ALIAS)
                .append('\n');
        block.append(" ".repeat(EXISTS_INNER_INDENT)).append("WHERE ").append(ANCHOR_ALIAS).append(".patient_id = ")
                .append(listAlias).append(".patient_id");
        for (PathPlanner.PathSegment segment : paths.getSegments()) {
            block.append('\n').append(" ".repeat(EXISTS_PREDICATE_INDENT)).append("AND ")
                    .append(existsBlock(segment).replace("\n", "\n    "));
        }
        block.append(')');
        return block.toString();
    }

    public List<String> predicatesOf(PathPlanner.PathSegment segment) {
        return constraintPredicates(segment.getConstraint(), segment.getAlias());
    }

    /** 约束谓词：实例过滤 -> 时间挂靠 -> 数值比较 -> 附加谓词（{t} 替换为别名；空别名输出裸列名） */
    public List<String> constraintPredicates(QueryPlan.Constraint constraint, String alias) {
        List<String> predicates = new ArrayList<>();
        if (!constraint.getInstanceCodes().isEmpty()) {
            List<String> instancePredicates = new ArrayList<>(constraint.getInstanceCodes().size());
            for (String instanceCode : constraint.getInstanceCodes()) {
                OntologyModel.OntMapping mapping = model.instanceMapping(instanceCode);
                if (mapping != null && mapping.getValueExpr() != null) {
                    instancePredicates.add(substituteColumn(mapping.getValueExpr(), alias));
                }
            }
            if (instancePredicates.size() == 1) {
                predicates.add(constraint.isNegative()
                        ? "NOT (" + instancePredicates.get(0) + ")" : instancePredicates.get(0));
            } else if (!instancePredicates.isEmpty()) {
                String joined = "(" + String.join(" OR ", instancePredicates) + ")";
                predicates.add(constraint.isNegative() ? "NOT " + joined : joined);
            }
        }
        if (constraint.hasTime()) {
            predicates.add(dialect.renderDateAfterDaysAgo(
                    columnRef(constraint.getDateColumn(), alias), constraint.getTimeDays()));
        }
        if (constraint.hasValue()) {
            predicates.add(columnRef(constraint.getValueColumn(), alias) + " "
                    + constraint.getValueOperator() + " " + ReasoningService.formatNumber(constraint.getValueNumber()));
        }
        for (String extra : constraint.getExtraPredicates()) {
            predicates.add(substituteColumn(extra, alias));
        }
        return predicates;
    }

    public List<String> eventTablePredicates(QueryPlan plan, String hostClassCode, String table) {
        List<QueryPlan.Constraint> hostConstraints = new ArrayList<>();
        boolean hasNegative = false;
        for (QueryPlan.Constraint constraint : plan.getConstraints()) {
            if (hostClassCode.equals(constraint.getHostClassCode())) {
                hostConstraints.add(constraint);
                hasNegative = hasNegative || constraint.isNegative();
            }
        }
        List<String> predicates = new ArrayList<>();
        int cohortSeq = 0;
        for (QueryPlan.Constraint constraint : hostConstraints) {
            if (constraint.isNegative()) {
                predicates.addAll(constraintPredicates(constraint, ""));
            } else if (hasNegative) {
                String alias = "c" + cohortSeq;
                cohortSeq = cohortSeq + 1;
                predicates.add(cohortExists(constraint, table, alias));
            } else {
                predicates.addAll(constraintPredicates(constraint, ""));
            }
        }
        return predicates;
    }

    public String cohortExists(QueryPlan.Constraint constraint, String table, String alias) {
        StringBuilder sql = new StringBuilder();
        sql.append("EXISTS (SELECT 1 FROM ").append(table).append(' ').append(alias);
        sql.append('\n').append("          WHERE ").append(alias).append(".patient_id = ").append(table)
                .append(".patient_id");
        List<String> inner = constraintPredicates(constraint, alias);
        for (String predicate : inner) {
            sql.append('\n').append("            AND ").append(predicate);
        }
        sql.append(')');
        return sql.toString();
    }

    public String substituteColumn(String template, String alias) {
        if (alias.isEmpty()) {
            return template.replace("{t}.", "");
        }
        return template.replace("{t}", alias);
    }

    public String columnRef(String column, String alias) {
        return alias.isEmpty() ? column : alias + "." + column;
    }

    public String substitute(String joinCondition, String eventAlias, String anchorAlias) {
        if (joinCondition == null) {
            return eventAlias + ".patient_id = " + anchorAlias + ".patient_id";
        }
        return joinCondition.replace("{t}", eventAlias).replace("{a}", anchorAlias);
    }

    public PathPlanner.PathSegment valueSegment(PathPlanner.PathPlan paths) {
        for (PathPlanner.PathSegment segment : paths.getSegments()) {
            if (segment.getConstraint().hasValue() && segment.getHops().size() == 1) {
                return segment;
            }
        }
        PathPlanner.PathSegment fallback = null;
        for (PathPlanner.PathSegment segment : paths.getSegments()) {
            if (!segment.getConstraint().getInstanceCodes().isEmpty() && segment.getHops().size() == 1
                    && decimalColumnOf(segment.getConstraint().getHostClassCode()) != null) {
                fallback = segment;
            }
        }
        return fallback;
    }

    public String measureColumnOf(PathPlanner.PathSegment segment) {
        if (segment.getConstraint().hasValue()) {
            return segment.getConstraint().getValueColumn();
        }
        return decimalColumnOf(segment.getConstraint().getHostClassCode());
    }

    public String decimalColumnOf(String classCode) {
        for (OntologyModel.OntAttribute attribute : model.attributesOf(classCode)) {
            if (!"decimal".equals(attribute.getDataType())) {
                continue;
            }
            OntologyModel.OntMapping mapping = model.attributeMapping(attribute.getCode());
            if (mapping == null) {
                continue;
            }
            if (mapping.getColumnName() != null) {
                return mapping.getColumnName();
            }
            if (mapping.getValueExpr() != null) {
                return mapping.getValueExpr().replace("{t}.", "");
            }
        }
        return null;
    }

    public QueryPlan.Constraint constraintOfHost(QueryPlan plan, String hostClassCode) {
        for (QueryPlan.Constraint constraint : plan.getConstraints()) {
            if (hostClassCode.equals(constraint.getHostClassCode())) {
                return constraint;
            }
        }
        return null;
    }
}
