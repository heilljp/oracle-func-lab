package com.example.oraclelab;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 퀴즈: 카탈로그 예제 중 "결과가 값 하나(1행 1열)"인 SQL 을 문제로 내고,
 * 정답은 실제 DB 에서 실행한 결과와 비교해 채점한다. (정답을 파일에 따로 적어 둘 필요가 없음)
 */
@Service
public class QuizService {

    public record Question(String funcId, String funcName, String category, String sql, String desc) {
    }

    /** 채점 결과 + 해설(문제 예제의 설명, 함수의 문법/설명/주의점) */
    public record Grade(boolean correct, String actual, String desc, String syntax, String summary, String notes) {
    }

    private final FuncCatalog catalog;
    private final SqlRunner runner;
    private volatile List<Question> pool;

    public QuizService(FuncCatalog catalog, SqlRunner runner) {
        this.catalog = catalog;
        this.runner = runner;
    }

    private List<Question> pool() {
        List<Question> p = pool;
        if (p == null) {
            synchronized (this) {
                if (pool == null) {
                    List<Question> list = new ArrayList<>();
                    for (FuncDoc f : catalog.all()) {
                        for (FuncDoc.Example ex : f.examples()) {
                            if (ex.oracleOnly() && !runner.isOracle()) continue;
                            try {
                                SqlRunner.Result r = runner.run(ex.sql());
                                if (r.columns().size() == 1 && r.rows().size() == 1) {
                                    list.add(new Question(f.id(), f.name(), f.category(), ex.sql(), ex.desc()));
                                }
                            } catch (Exception ignored) {
                                // 현재 DB 에서 실행되지 않는 예제는 문제에서 제외
                            }
                        }
                    }
                    pool = list;
                }
                p = pool;
            }
        }
        return p;
    }

    public Optional<Question> next(String category) {
        List<Question> candidates = pool().stream()
                .filter(q -> category == null || category.isBlank() || q.category().equals(category))
                .toList();
        if (candidates.isEmpty()) return Optional.empty();
        return Optional.of(candidates.get(ThreadLocalRandom.current().nextInt(candidates.size())));
    }

    public Grade grade(String funcId, String sql, String answer) {
        Question q = pool().stream()
                .filter(x -> x.sql().equals(sql) && (funcId == null || x.funcId().equals(funcId)))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("출제된 문제가 아닙니다."));
        String actual = runner.run(sql).rows().get(0).get(0);
        FuncDoc f = catalog.find(q.funcId()).orElse(null);
        return new Grade(same(actual, answer), actual == null ? "NULL" : actual, nz(q.desc()),
                f == null ? "" : nz(f.syntax()), f == null ? "" : nz(f.summary()), f == null ? "" : nz(f.notes()));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static boolean same(String actual, String answer) {
        String a = actual == null ? "" : actual.strip();
        String b = answer == null ? "" : answer.strip();
        if (a.isEmpty() && (b.isEmpty() || b.equalsIgnoreCase("null"))) return true;
        try {
            return new BigDecimal(a).compareTo(new BigDecimal(b)) == 0;
        } catch (NumberFormatException e) {
            return a.equals(b);
        }
    }
}
