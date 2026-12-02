package com.example.oraclelab;

import java.util.List;

/** plsql.json 한 항목: PL/SQL 학습 주제 하나 */
public record PlsqlTopic(
        String id,
        String category,
        String title,
        String summary,
        String code,
        String output,
        String notes,
        boolean usesEmp,
        List<Quiz> quiz) {

    public record Quiz(String q, List<String> choices, int answer, String explain) {
    }
}
