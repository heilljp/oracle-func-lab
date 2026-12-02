package com.example.oraclelab;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Oracle DBMS_XPLAN 출력 형식의 샘플로 실행계획 기반 가이드(planAdvice)를 검증한다. (H2 에서 실행) */
@SpringBootTest
@ActiveProfiles("h2")
class QueryAdvisorPlanTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired QueryAdvisor advisor;
    @Autowired TuningService tuning;

    private static List<String> lines(String s) {
        return Arrays.asList(s.split("\n"));
    }

    private List<QueryAdvisor.Advice> run(String sql, String plan, boolean actual) {
        return jdbc.execute((ConnectionCallback<List<QueryAdvisor.Advice>>) con -> advisor.analyze(con, sql, lines(plan), actual));
    }

    @Test
    void planBasedAdvice() {
        tuning.setup();
        String full = """
                Plan hash value: 1234567890

                -------------------------------------------------------------------------------------------------
                | Id  | Operation         | Name    | Starts | E-Rows | A-Rows |   A-Time   | Buffers | Reads  |
                -------------------------------------------------------------------------------------------------
                |*  1 |  TABLE ACCESS FULL| T_ORDER |      1 |      2 |   5000 |00:00:00.01 |    1700 |   1690 |
                -------------------------------------------------------------------------------------------------

                Predicate Information (identified by operation id):
                ---------------------------------------------------

                   1 - filter("CUST_ID"=777)
                """;
        var a = run("SELECT order_id FROM t_order WHERE cust_id = 777", full, true);
        a.forEach(x -> System.out.println("[FULL] " + x.level() + " | " + x.title() + " | " + x.sql()));
        assertTrue(a.stream().anyMatch(x -> x.title().contains("Id 1: T_ORDER 를 Full Scan") && x.level().equals("warn")));
        assertTrue(a.stream().anyMatch(x -> x.title().startsWith("예상/실제 행 수 차이") && x.sql().contains("T_ORDER")));

        String conv = full.replace("filter(\"CUST_ID\"=777)", "filter(TO_NUMBER(\"CUST_CODE\")=777)");
        var b = run("SELECT cust_name FROM t_cust WHERE cust_code = '777'", conv, false);
        b.forEach(x -> System.out.println("[CONV] " + x.level() + " | " + x.title()));
        assertTrue(b.stream().anyMatch(x -> x.level().equals("bad") && x.title().contains("암묵적 형변환 의심")));

        // 소량 테이블(EMP)은 Full Scan 이어도 지적하지 않는다
        String emp = full.replace("T_ORDER", "EMP    ").replace("filter(\"CUST_ID\"=777)", "filter(\"DEPTNO\"=10)");
        var c = run("SELECT ename FROM emp WHERE deptno = 10", emp, false);
        c.forEach(x -> System.out.println("[EMP] " + x.level() + " | " + x.title()));
        assertTrue(c.stream().noneMatch(x -> x.title().contains("Full Scan")));

        // K/M 접미사 파싱 (E-Rows 1000K vs A-Rows 200K → 5배라 지적 안 함, 20 vs 200K 는 지적)
        String km = full.replace("|      2 |   5000 |", "|     20 |   200K |");
        assertTrue(run("SELECT 1 FROM t_order WHERE cust_id = 1", km, true).stream().anyMatch(x -> x.title().startsWith("예상/실제 행 수 차이")));
        String km2 = full.replace("|      2 |   5000 |", "|   1000K|   200K |");
        assertTrue(run("SELECT 1 FROM t_order WHERE cust_id = 1", km2, true).stream().noneMatch(x -> x.title().startsWith("예상/실제 행 수 차이")));
    }
}
