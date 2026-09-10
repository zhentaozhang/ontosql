package com.ontoiq.ontology.reasoning;

import com.ontoiq.ontology.Mention;
import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.QueryPlan;
import com.ontoiq.trace.TraceContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.ontoiq.ontology.reasoning.ReasoningSupport.constraintOfHost;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.dateColumnOf;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.nearestConstraintOfHost;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.reachableEventClasses;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.resolveDateColumn;
import static com.ontoiq.ontology.reasoning.ReasoningSupport.tableNameOf;

/**
 * 时间就近挂靠解析器（TIME_ATTACH_PROXIMITY）：
 * 将自然语言时间窗口就近挂靠到最合理的事件类日期列。
 */
public class TimeConstraintAttacher {

    private static final String RULE_TIME_ATTACH = "TIME_ATTACH_PROXIMITY";

    private final OntologyModel model;

    public TimeConstraintAttacher(OntologyModel model) {
        this.model = model;
    }

    public void apply(QueryPlan plan, TraceContext.TraceStep step) {
        for (Mention mention : plan.getMentions()) {
            if (!Mention.TYPE_TIME.equals(mention.getType())) {
                continue;
            }
            List<EventCandidate> candidates = eventCandidates(plan.getQuestion(), mention);
            if (candidates.isEmpty()) {
                plan.addWarning("时间词 " + mention.getText() + " 未找到就近事件词，未挂靠");
                step.kv("时间挂靠", mention.getText() + "（" + mention.getTimeDays() + " 天）", "未找到事件词，未挂靠",
                        RULE_TIME_ATTACH);
                continue;
            }
            EventCandidate chosen = candidates.get(0);
            String dateColumn = resolveDateColumn(model, chosen.eventClassCode);
            if (dateColumn == null) {
                plan.addWarning("事件类 " + chosen.eventClassCode + " 无法确定日期列，时间未挂靠");
                continue;
            }
            OntologyModel.OntClass host = model.classByCode(chosen.eventClassCode);
            String hostTable = tableNameOf(model, chosen.eventClassCode);
            QueryPlan.Constraint constraint = nearestConstraintOfHost(plan, chosen.eventClassCode,
                    mention.getBegin().intValue());
            if (constraint == null) {
                constraint = new QueryPlan.Constraint(mention.getText(), mention.getBegin());
                constraint.setHostClassCode(chosen.eventClassCode);
                plan.getConstraints().add(constraint);
            }
            constraint.setTimeDays(mention.getTimeDays());
            constraint.setDateColumn(dateColumn);
            constraint.setTimeText(mention.getText());
            String hostName = host == null ? chosen.eventClassCode : host.getNameCn();
            step.kv("时间挂靠", mention.getText() + "（" + mention.getTimeDays() + " 天）",
                    hostTable + "." + dateColumn + "（" + hostName + "）", RULE_TIME_ATTACH);
            for (EventCandidate rejected : candidates.subList(1, candidates.size())) {
                step.text("未挂到 " + tableNameOf(model, rejected.eventClassCode) + "." + dateColumnOf(model, rejected.eventClassCode)
                        + "：事件词「" + rejected.marker + "」距离 " + rejected.distance
                        + "，远于「" + chosen.marker + "」距离 " + chosen.distance, "info");
            }
            for (String eventClassCode : reachableEventClasses(model)) {
                boolean found = false;
                for (EventCandidate candidate : candidates) {
                    if (candidate.eventClassCode.equals(eventClassCode)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    step.text("未挂到 " + tableNameOf(model, eventClassCode) + "." + dateColumnOf(model, eventClassCode)
                            + "：问题中未出现该事件词", "info");
                }
            }
        }
    }

    /** 事件词候选：锚点可达的事件类按（先距离、再左侧、类序）排序 */
    private List<EventCandidate> eventCandidates(String question, Mention time) {
        List<EventCandidate> candidates = new ArrayList<>();
        if (question == null) {
            return candidates;
        }
        for (String eventClassCode : reachableEventClasses(model)) {
            MarkerHit hit = nearestMarker(question, eventClassCode, time.getBegin().intValue(),
                    time.getEnd().intValue());
            if (hit == null) {
                continue;
            }
            candidates.add(new EventCandidate(eventClassCode, hit.marker, hit.distance, hit.leftSide));
        }
        candidates.sort((a, b) -> {
            int distance = Long.compare(a.distance, b.distance);
            if (distance != 0) {
                return distance;
            }
            int side = Integer.compare(a.sideRank(), b.sideRank());
            if (side != 0) {
                return side;
            }
            return a.eventClassCode.compareTo(b.eventClassCode);
        });
        return candidates;
    }

    private MarkerHit nearestMarker(String question, String eventClassCode, int timeBegin, int timeEnd) {
        List<String> markers = new ArrayList<>();
        OntologyModel.OntClass eventClass = model.classByCode(eventClassCode);
        if (eventClass != null) {
            markers.add(eventClass.getNameCn());
        }
        for (Map.Entry<String, List<String>> entry : ReasoningSupport.EVENT_MARKERS.entrySet()) {
            if (entry.getKey().equals(eventClassCode)) {
                markers.addAll(entry.getValue());
            }
        }
        MarkerHit best = null;
        for (String marker : markers) {
            int idx = question.indexOf(marker);
            while (idx >= 0) {
                int markerEnd = idx + marker.length();
                long distance;
                boolean leftSide;
                if (markerEnd <= timeBegin) {
                    distance = timeBegin - markerEnd;
                    leftSide = true;
                } else if (idx >= timeEnd) {
                    distance = idx - timeEnd;
                    leftSide = false;
                } else {
                    distance = 0L;
                    leftSide = true;
                }
                if (best == null || distance < best.distance) {
                    best = new MarkerHit(marker, distance, leftSide);
                }
                idx = question.indexOf(marker, idx + 1);
            }
        }
        return best;
    }

    /** 事件词命中 */
    private static class MarkerHit {
        private final String marker;
        private final long distance;
        private final boolean leftSide;

        MarkerHit(String marker, long distance, boolean leftSide) {
            this.marker = marker;
            this.distance = distance;
            this.leftSide = leftSide;
        }
    }

    /** 事件类候选（时间挂靠排序用） */
    private static class EventCandidate {
        private final String eventClassCode;
        private final String marker;
        private final long distance;
        private final boolean leftSide;

        EventCandidate(String eventClassCode, String marker, long distance, boolean leftSide) {
            this.eventClassCode = eventClassCode;
            this.marker = marker;
            this.distance = distance;
            this.leftSide = leftSide;
        }

        int sideRank() {
            return leftSide ? 0 : 1;
        }
    }
}
