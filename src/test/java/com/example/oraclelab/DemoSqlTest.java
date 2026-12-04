package com.example.oraclelab;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 이론 정리·용어 사전의 실습 SQL 이 모두 (H2 에서) 오류 없이 실행되는지, 핵심 결과가 설명과 맞는지 점검한다. */
@SpringBootTest
@ActiveProfiles("h2")
class DemoSqlTest {

    @Autowired SqlRunner runner;
    @Autowired TheoryCatalog theory;
    @Autowired GlossaryCatalog glossary;

    @Test
    void allDemoSqlRuns() {
        List<String> failures = new ArrayList<>();
        int count = 0;
        for (TheoryTopic t : theory.all()) {
            if (t.demo() == null) continue;
            for (TheoryTopic.Demo d : t.demo()) {
                count++;
                check(failures, "이론 " + t.id() + " / " + d.title(), d.title(), d.sql());
            }
        }
        for (GlossaryTerm g : glossary.all()) {
            if (g.demo() == null) continue;
            for (GlossaryTerm.Demo d : g.demo()) {
                count++;
                check(failures, "용어 " + g.term() + " / " + d.title(), d.title(), d.sql());
            }
        }
        assertTrue(count >= 150, "실습 SQL 이 너무 적음: " + count);
        assertTrue(failures.isEmpty(), "실패한 실습 SQL:\n" + String.join("\n", failures));
    }

    /** 제목에 '오류' 가 있는 예제는 오류를 보여 주려는 쿼리이므로 반드시 실패해야 하고, 나머지는 성공해야 한다. */
    private void check(List<String> failures, String label, String title, String sql) {
        boolean expectError = title.contains("오류");
        try {
            runner.run(sql);
            if (expectError) failures.add(label + " : 오류가 나야 하는데 성공함");
        } catch (Exception e) {
            if (!expectError) failures.add(label + " : " + e.getMessage());
        }
    }

    private SqlRunner.Result demo(String topicId, String titlePrefix) {
        TheoryTopic t = theory.find(topicId).orElseThrow();
        TheoryTopic.Demo d = t.demo().stream().filter(x -> x.title().contains(titlePrefix)).findFirst().orElseThrow();
        return runner.run(d.sql());
    }

    @Test
    void keyResultsMatchExplanations() {
        // 한눈에 정리 ⑤: 4개 테이블 조인으로 원본 5행이 손실·불일치 없이 복원
        assertEquals(List.of("5", "5", "0"), demo("norm_summary", "최종 4개 테이블").rows().get(0));
        // 5NF ⑫: 세 투영을 모두 조인하면 원래 4행, 가짜 행 0
        assertEquals(List.of("4", "4", "0"), demo("norm_4nf5nf", "세 개를 모두 조인").rows().get(0));
        // 반정규화 ③: 부서 20 만 불일치
        List<List<String>> rows = demo("norm_denorm", "동기화를 놓치면").rows();
        assertEquals("불일치", rows.stream().filter(r -> r.get(0).equals("20")).findFirst().orElseThrow().get(5));
        assertEquals(2, rows.stream().filter(r -> r.get(5).equals("일치")).count());
        // 1NF ④: 행 분리 결과 6행
        assertEquals(6, demo("norm_1nf", "행으로 분리 — 회원취미").rows().size());
    }

    /** H2 는 허용하지만 Oracle 에서는 ORA-00903/00923 등이 나는 예약어 별칭(raw, level, size …)을 막는다. */
    @Test
    void noOracleReservedWordAliases() {
        java.util.Set<String> reserved = java.util.Set.of("ACCESS","ADD","ALL","ALTER","AUDIT","CHAR","CHECK","CLUSTER","COLUMN","COMMENT",
            "COMPRESS","CONNECT","CREATE","CURRENT","DATE","DECIMAL","DEFAULT","DELETE","DESC","DROP","EXCLUSIVE","FILE","FLOAT","GRANT",
            "IDENTIFIED","IMMEDIATE","INCREMENT","INDEX","INITIAL","INSERT","INTEGER","LEVEL","LOCK","LONG","MAXEXTENTS","MINUS","MODE",
            "MODIFY","NOAUDIT","NOCOMPRESS","NOWAIT","NUMBER","OFFLINE","ONLINE","OPTION","PCTFREE","PRIOR","PUBLIC","RAW","RENAME",
            "RESOURCE","REVOKE","ROW","ROWID","ROWNUM","ROWS","SESSION","SHARE","SIZE","SMALLINT","START","SUCCESSFUL","SYNONYM","SYSDATE",
            "TABLE","TRIGGER","UID","UNIQUE","UPDATE","USER","VALIDATE","VALUES","VARCHAR","VARCHAR2","VIEW","WHENEVER");
        java.util.regex.Pattern[] pats = {
            java.util.regex.Pattern.compile("\\bAS\\s+([A-Za-z_]\\w*)", java.util.regex.Pattern.CASE_INSENSITIVE),
            java.util.regex.Pattern.compile("(?:^|,|\\bWITH)\\s*([A-Za-z_]\\w*)\\s+AS\\s*\\(", java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.MULTILINE)
        };
        List<String> bad = new ArrayList<>();
        List<String[]> all = new ArrayList<>();
        for (TheoryTopic t : theory.all()) if (t.demo() != null) for (TheoryTopic.Demo d : t.demo()) all.add(new String[]{t.id() + "/" + d.title(), d.sql()});
        for (GlossaryTerm g : glossary.all()) if (g.demo() != null) for (GlossaryTerm.Demo d : g.demo()) all.add(new String[]{g.term() + "/" + d.title(), d.sql()});
        for (String[] a : all) {
            String s = a[1].replaceAll("'(?:[^']|'')*'", "''");
            for (java.util.regex.Pattern p : pats) {
                java.util.regex.Matcher m = p.matcher(s);
                while (m.find()) if (reserved.contains(m.group(1).toUpperCase())) bad.add(a[0] + " : " + m.group(1));
            }
        }
        assertTrue(bad.isEmpty(), "Oracle 예약어를 별칭으로 사용:\n" + String.join("\n", bad));
    }
}
