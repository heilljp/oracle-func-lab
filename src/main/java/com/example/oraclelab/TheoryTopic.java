package com.example.oraclelab;

import java.util.List;

/** theory.json 한 항목: 이론 정리 주제 하나 (여러 절 + 핵심 요약 + 확인 퀴즈) */
public record TheoryTopic(
        String id,
        String category,
        String title,
        String summary,
        List<Section> sections,
        List<String> keypoints,
        List<Quiz> quiz,
        List<Demo> demo) {

    /** 실제로 실행해 보는 SQL 한 단계 (title: 제목, desc: 무엇을 보는지·기대 결과) */
    public record Demo(String title, String desc, String sql) {
    }

    /** heading: 절 제목 / body: 문단들 / table: 표(선택) / example: 예시 코드·데이터(선택) */
    public record Section(String heading, List<String> body, Table table, String example) {
    }

    public record Table(List<String> head, List<List<String>> rows) {
    }

    public record Quiz(String q, List<String> choices, int answer, String explain) {
    }
}
