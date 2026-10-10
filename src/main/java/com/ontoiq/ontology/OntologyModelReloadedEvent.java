package com.ontoiq.ontology;

/**
 * 本体模型热重载通知事件：在 OntologyRepository 重新加载后发布，
 * 触发查询管线组件（NER、推理、规划、SQL构建等）原子刷新运行时快照。
 */
public record OntologyModelReloadedEvent(OntologyModel model, long version) {
}
