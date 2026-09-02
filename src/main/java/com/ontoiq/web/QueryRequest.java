package com.ontoiq.web;

/**
 * 查询请求体：{"question": "..."}。
 *
 */
public class QueryRequest {

    private String question;
    private Boolean forceMock;

    public String getQuestion() {
        return question;
    }

    public void setQuestion(String question) {
        this.question = question;
    }

    public Boolean getForceMock() {
        return forceMock;
    }

    public void setForceMock(Boolean forceMock) {
        this.forceMock = forceMock;
    }

    @Override
    public String toString() {
        return "QueryRequest{question='" + question + "', forceMock=" + forceMock + "}";
    }
}
