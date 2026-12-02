package com.example.oraclelab;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.function.Supplier;

/** PL/SQL 학습(읽기 + 퀴즈)과 PL/SQL 실습장 */
@Controller
public class PlsqlController {

    private final PlsqlCatalog catalog;
    private final PlsqlLabService lab;
    private final SqlRunner runner;

    public PlsqlController(PlsqlCatalog catalog, PlsqlLabService lab, SqlRunner runner) {
        this.catalog = catalog;
        this.lab = lab;
        this.runner = runner;
    }

    // ---------- 화면 ----------

    @GetMapping("/plsql")
    public String index(Model model) {
        model.addAttribute("total", catalog.all().size());
        return "plsql";
    }

    @GetMapping("/plsql/quiz")
    public String quizPage(@RequestParam(required = false) String topic, Model model) {
        model.addAttribute("categories", catalog.byCategory().keySet());
        model.addAttribute("topicId", topic == null ? "" : topic);
        return "plsql-quiz";
    }

    @GetMapping("/plsql/{id}")
    public String topic(@PathVariable String id, Model model) {
        PlsqlTopic t = catalog.find(id).orElseThrow(() -> new NoSuchElementException("없는 주제: " + id));
        model.addAttribute("p", t);
        return "plsql-topic";
    }

    @GetMapping("/plsql-lab")
    public String labPage(@RequestParam(required = false) String load, Model model) {
        String script = "";
        String title = "";
        if (load != null) {
            Optional<PlsqlTopic> t = catalog.find(load);
            if (t.isPresent()) {
                script = catalog.labScript(t.get());
                title = t.get().title();
            }
        }
        model.addAttribute("script", script);
        model.addAttribute("loadedTitle", title);
        model.addAttribute("topics", catalog.all());
        model.addAttribute("oracle", runner.isOracle());
        return "plsql-lab";
    }

    // ---------- API: 퀴즈 ----------

    @GetMapping("/api/plsql/quiz/next")
    @ResponseBody
    public Map<String, Object> next(@RequestParam(required = false) String category,
                                    @RequestParam(required = false) String topic) {
        return catalog.randomQuestion(category, topic)
                .<Map<String, Object>>map(q -> Map.of("ok", true, "qid", q.qid(), "topic", q.topicTitle(),
                        "category", q.category(), "q", q.quiz().q(), "choices", q.quiz().choices()))
<<<<<<< HEAD
                .orElse(Map.of("ok", false, "error", "출제할 문제가 없습니다._브런치02"));
=======
<<<<<<< HEAD
                .orElse(Map.of("ok", false, "error", "출제할 문제가 없습니다.!.."));
=======
                .orElse(Map.of("ok", false, "error", "출제할 문제가 없습니다._브런치02"));
>>>>>>> 브런치02
>>>>>>> main
    }

    @PostMapping("/api/plsql/quiz/check")
    @ResponseBody
    public Map<String, Object> check(@RequestBody Map<String, Object> body) {
        Optional<PlsqlCatalog.Question> q = catalog.question(String.valueOf(body.get("qid")));
<<<<<<< HEAD
        if (q.isEmpty()) return Map.of("ok", false, "error", "출제된 문제가 아닙니다._브런치02");
=======
<<<<<<< HEAD
        if (q.isEmpty()) return Map.of("ok", false, "error", "출제된 문제가 아닙니다.!...");
=======
        if (q.isEmpty()) return Map.of("ok", false, "error", "출제된 문제가 아닙니다._브런치02");
>>>>>>> 브런치02
>>>>>>> main
        int choice;
        try {
            choice = Integer.parseInt(String.valueOf(body.get("choice")));
        } catch (NumberFormatException e) {
            return Map.of("ok", false, "error", "보기를 선택하세요.");
        }
        PlsqlTopic.Quiz z = q.get().quiz();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("correct", choice == z.answer());
        m.put("answer", z.answer());
        m.put("answerText", z.choices().get(z.answer()));
        m.put("explain", z.explain());
        m.put("topicId", q.get().topicId());
        m.put("topic", q.get().topicTitle());
        return m;
    }

    // ---------- API: 실습장 ----------

    @GetMapping("/api/plsql/{id}/script")
    @ResponseBody
    public Map<String, Object> script(@PathVariable String id) {
        return catalog.find(id).<Map<String, Object>>map(t -> Map.of("ok", true, "title", t.title(),
                        "script", catalog.labScript(t)))
                .orElse(Map.of("ok", false, "error", "없는 주제: " + id));
    }

    @PostMapping("/api/plab/validate")
    @ResponseBody
    public Map<String, Object> validate(@RequestBody Map<String, Object> body) {
        return guarded(() -> Map.of("units", lab.dryRun(String.valueOf(body.get("script")))));
    }

    @PostMapping("/api/plab/run")
    @ResponseBody
    public Map<String, Object> run(@RequestBody Map<String, Object> body) {
        return guarded(() -> Map.of("results", lab.run(String.valueOf(body.get("script")))));
    }

    @GetMapping("/api/plab/objects")
    @ResponseBody
    public Map<String, Object> objects() {
        return guarded(() -> Map.of("objects", lab.objects()));
    }

    @PostMapping("/api/plab/reset")
    @ResponseBody
    public Map<String, Object> reset() {
        return guarded(() -> Map.of("dropped", lab.reset()));
    }

    @GetMapping("/api/plab/check")
    @ResponseBody
    public Map<String, Object> checkPrivs() {
        return guarded(() -> Map.of("items", lab.checkPrivileges()));
    }

    private static Map<String, Object> guarded(Supplier<Map<String, Object>> action) {
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.putAll(action.get());
            return m;
        } catch (IllegalArgumentException | IllegalStateException e) {
            return Map.of("ok", false, "error", e.getMessage());
        } catch (Exception e) {
            Throwable t = e.getCause() != null ? e.getCause() : e;
            String msg = t.getMessage() == null ? t.toString() : t.getMessage();
            int i = msg.indexOf('\n');
            return Map.of("ok", false, "error", i < 0 ? msg : msg.substring(0, i));
        }
    }
}
