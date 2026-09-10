package com.ontoiq.ontology.reasoning;

import com.ontoiq.ontology.Mention;
import com.ontoiq.ontology.OntologyModel;
import com.ontoiq.ontology.QueryPlan;
import com.ontoiq.trace.TraceContext;

import java.util.ArrayList;
import java.util.List;

/**
 * 歧义检测器：
 * 识别同一词面命中多个跨类候选实例的情形，记录 warn 轨迹并计入置信度扣分。
 */
public class AmbiguityDetector {

    private final OntologyModel model;

    public AmbiguityDetector(OntologyModel model) {
        this.model = model;
    }

    public void apply(QueryPlan plan, TraceContext.TraceStep step) {
        int count = 0;
        for (Mention mention : plan.getMentions()) {
            if (!mention.isEntity() || mention.getCandidateInstanceCodes() == null) {
                continue;
            }
            if (mention.getCandidateInstanceCodes().size() <= 1) {
                continue;
            }
            List<String> classNames = new ArrayList<>();
            for (String code : mention.getCandidateInstanceCodes()) {
                OntologyModel.OntInstance instance = model.instanceByCode(code);
                OntologyModel.OntClass clazz = instance == null ? null : model.classByCode(instance.getClassCode());
                classNames.add(clazz == null ? "?" : clazz.getNameCn());
            }
            count = count + 1;
            step.text("「" + mention.getText() + "」同词命中 " + mention.getCandidateInstanceCodes().size()
                    + " 个跨类实例（" + String.join("/", classNames) + "），无法消歧，默认取 "
                    + mention.getInstanceCode(), "warn");
        }
        plan.setAmbiguityCount(Integer.valueOf(count));
        if (count == 0) {
            step.text("无未决歧义", "ok");
        }
    }
}
