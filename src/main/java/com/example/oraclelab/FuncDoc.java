package com.example.oraclelab;

import java.util.List;

/** functions.json 한 항목(함수 하나)의 설명 데이터 */
public record FuncDoc(
        String id,
        String category,
        String name,
        String syntax,
        String summary,
        String notes,
        List<Example> examples) {

    /** oracleOnly: H2 데모 모드에서는 실행되지 않는 Oracle 전용 문법 (자가점검/퀴즈에서 건너뜀) */
    public record Example(String sql, String desc, boolean oracleOnly) {
    }
}
