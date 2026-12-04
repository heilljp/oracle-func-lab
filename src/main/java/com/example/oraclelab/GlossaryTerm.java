package com.example.oraclelab;

import java.util.List;

/** glossary.json 한 항목: 용어 하나 (정의·영문·분류·관련어·한 줄 팁, 선택: 상세 설명 문단 detail 과 예시 example) */
public record GlossaryTerm(
        String term,
        String en,
        String category,
        String def,
        String tip,
        List<String> related,
        List<String> detail,
        String example,
        List<Demo> demo) {

    /** 실제 EMP/DEPT 데이터에 직접 실행해 보는 SQL 한 단계 (title: 제목, desc: 무엇을 보는지·기대 결과) */
    public record Demo(String title, String desc, String sql) {
    }
}
