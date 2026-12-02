package com.example.oraclelab;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@Controller
public class LabController {

    private final FuncCatalog catalog;
    private final SqlRunner runner;
    private final QuizService quiz;

    public LabController(FuncCatalog catalog, SqlRunner runner, QuizService quiz) {
        this.catalog = catalog;
        this.runner = runner;
        this.quiz = quiz;
    }

    // ---------- 화면 ----------

    @GetMapping("/")
    public String home(@RequestParam(required = false) String q, Model model) {
        model.addAttribute("q", q == null ? "" : q);
        model.addAttribute("hits", q == null || q.isBlank() ? List.of() : catalog.search(q));
        model.addAttribute("total", catalog.all().size());
        return "index";
    }

    @GetMapping("/function/{id}")
    public String function(@PathVariable String id, Model model) {
        FuncDoc f = catalog.find(id).orElseThrow(() -> new NoSuchElementException("없는 함수: " + id));
        model.addAttribute("f", f);
        return "function";
    }

    @GetMapping("/playground")
    public String playground() {
        return "playground";
    }

    @GetMapping("/quiz")
    public String quizPage(Model model) {
        model.addAttribute("categories", catalog.byCategory().keySet());
        return "quiz";
    }

    @GetMapping("/settings")
    public String settings() {
        return "settings";
    }

    @GetMapping("/selftest")
    public String selftestPage() {
        return "selftest";
    }

    // ---------- API ----------

    @PostMapping("/api/run")
    @ResponseBody
    public Map<String, Object> run(@RequestBody Map<String, String> body) {
        return execute(body.get("sql"));
    }

    @GetMapping("/api/quiz/next")
    @ResponseBody
    public Map<String, Object> next(@RequestParam(required = false) String category) {
        return quiz.next(category)
                .<Map<String, Object>>map(q -> Map.of("ok", true, "sql", q.sql(), "func", q.funcName(),
                        "funcId", q.funcId(), "category", q.category()))
                .orElse(Map.of("ok", false, "error", "출제할 문제가 없습니다."));
    }

    @PostMapping("/api/quiz/check")
    @ResponseBody
    public Map<String, Object> check(@RequestBody Map<String, String> body) {
        try {
            QuizService.Grade g = quiz.grade(body.get("funcId"), body.get("sql"), body.get("answer"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.put("correct", g.correct());
            m.put("actual", g.actual());
            m.put("desc", g.desc());
            m.put("syntax", g.syntax());
            m.put("summary", g.summary());
            m.put("notes", g.notes());
            return m;
        } catch (IllegalArgumentException | DataAccessException e) {
            return Map.of("ok", false, "error", errorText(e));
        }
    }

    /** 카탈로그의 모든 예제를 현재 DB 에서 실행해 보고 성공/실패를 알려준다 (Oracle/H2 호환성 점검용). */
    @GetMapping("/api/selftest")
    @ResponseBody
    public List<Map<String, Object>> selftest() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (FuncDoc f : catalog.all()) {
            for (FuncDoc.Example ex : f.examples()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("func", f.name());
                row.put("sql", ex.sql());
                if (ex.oracleOnly() && !runner.isOracle()) {
                    row.put("ok", true);
                    row.put("skipped", true);
                    row.put("preview", "Oracle 전용 문법 - H2 데모에서는 건너뜀");
                    out.add(row);
                    continue;
                }
                try {
                    SqlRunner.Result r = runner.run(ex.sql());
                    row.put("ok", true);
                    row.put("preview", r.rows().isEmpty() ? "(0행)" : String.join(" | ",
                            r.rows().get(0).stream().map(v -> v == null ? "NULL" : v).toList()));
                } catch (Exception e) {
                    row.put("ok", false);
                    row.put("error", errorText(e));
                }
                out.add(row);
            }
        }
        return out;
    }

    // ---------- 내부 ----------

    private Map<String, Object> execute(String sql) {
        try {
            SqlRunner.Result r = runner.run(sql);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.put("columns", r.columns());
            m.put("rows", r.rows());
            m.put("truncated", r.truncated());
            m.put("elapsedMs", r.elapsedMs());
            return m;
        } catch (IllegalArgumentException e) {
            return Map.of("ok", false, "error", e.getMessage());
        } catch (DataAccessException e) {
            return Map.of("ok", false, "error", errorText(e));
        }
    }

    /** DB 오류는 가장 안쪽 원인(ORA-xxxxx 메시지)을 보여 준다. */
    private static String errorText(Exception e) {
        Throwable t = e instanceof DataAccessException dae ? dae.getMostSpecificCause() : e;
        return firstLine(t.getMessage());
    }

    private static String firstLine(String s) {
        if (s == null) return "알 수 없는 오류";
        int i = s.indexOf('\n');
        return (i < 0 ? s : s.substring(0, i)).strip();
    }
}
