package com.example.oraclelab;

import java.util.List;

/** tuning.json 의 시나리오 한 개. variants 를 같은 조건에서 나란히 실행·비교한다. */
public record TuningScenario(String id, String title, String goal, List<String> lessons, List<Variant> variants) {

<<<<<<< HEAD
    /** prep: 이 변형을 실행하기 전에 만들어 둘 인덱스 이름들 (그 외 실습용 인덱스는 모두 삭제됨.삭제됨.....) */
=======
    /** prep: 이 변형을 실행하기 전에 만들어 둘 인덱스 이름들 (그 외 실습용 인덱스는 모두 삭제됨!!!!!) */
>>>>>>> 브런치02
    public record Variant(String label, List<String> prep, String sql) {
    }
}
