package com.example.oraclelab;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** 실행계획 분석기(/plan) 와 튜닝 실습(/tuning) */
@Controller
public class TuningController {

    private final PlanService plans;
    private final TuningService tuning;
    private final QueryAdvisor advisor;

    public TuningController(PlanService plans, TuningService tuning, QueryAdvisor advisor) {
        this.plans = plans;
        this.tuning = tuning;
        this.advisor = advisor;
    }

    // ---------- 화면 ----------

    @GetMapping("/plan")
    public String planPage() {
        return "plan";
    }

    @GetMapping("/tuning")
    public String tuningPage(Model model) {
        model.addAttribute("scenarios", tuning.scenarios());
        return "tuning";
    }

    // ---------- API ----------

    @PostMapping("/api/plan")
    @ResponseBody
    public Map<String, Object> plan(@RequestBody Map<String, String> body) {
        return guarded(() -> {
            PlanService.Mode mode = "ACTUAL".equalsIgnoreCase(body.get("mode"))
                    ? PlanService.Mode.ACTUAL : PlanService.Mode.ESTIMATED;
            return Map.of("plan", plans.explain(body.get("sql"), mode, false));
        });
    }

    /** SQL*Plus AUTOTRACE 와 같은 결과: (결과 행) + 실행계획 + 실행 통계 */
    @PostMapping("/api/autotrace")
    @ResponseBody
    public Map<String, Object> autotrace(@RequestBody Map<String, Object> body) {
        return guarded(() -> Map.of("trace", plans.autotrace(String.valueOf(body.get("sql")),
                !Boolean.FALSE.equals(body.get("showRows")))));
    }

    /** SQL 을 실행하지 않고 튜닝 가이드(규칙 점검 + 필요 인덱스)만 만든다. */
    @PostMapping("/api/advise")
    @ResponseBody
    public Map<String, Object> advise(@RequestBody Map<String, String> body) {
        return guarded(() -> Map.of("advice", advisor.adviseOnly(body.get("sql"))));
    }

    @GetMapping("/api/plan/check")
    @ResponseBody
    public Map<String, Object> check() {
        return guarded(() -> Map.of("checks", plans.checkPrivileges()));
    }

    @GetMapping("/api/tuning/status")
    @ResponseBody
    public Map<String, Object> status() {
        return guarded(() -> tuning.status());
    }

    @PostMapping("/api/tuning/setup")
    @ResponseBody
    public Map<String, Object> setup() {
        return guarded(() -> {
            tuning.setup();
            return tuning.status();
        });
    }

    @PostMapping("/api/tuning/reset")
    @ResponseBody
    public Map<String, Object> reset() {
        return guarded(() -> {
            tuning.reset();
            return tuning.status();
        });
    }

    @PostMapping("/api/tuning/compare")
    @ResponseBody
    @SuppressWarnings("unchecked")
    public Map<String, Object> compare(@RequestBody Map<String, Object> body) {
        return guarded(() -> {
            List<String> sqls = body.get("sqls") instanceof List<?> l
                    ? l.stream().map(o -> o == null ? "" : o.toString()).toList() : List.of();
            return Map.of("variants", tuning.compare(String.valueOf(body.get("id")), sqls));
        });
    }

    // ---------- 내부 ----------

    private Map<String, Object> guarded(java.util.function.Supplier<Map<String, Object>> action) {
        try {
            Map<String, Object> m = new LinkedHashMap<>(action.get());
            m.put("ok", true);
            return m;
        } catch (IllegalArgumentException | IllegalStateException | NoSuchElementException e) {
            return Map.of("ok", false, "error", String.valueOf(e.getMessage()));
        } catch (DataAccessException e) {
            String msg = e.getMostSpecificCause().getMessage();
            return Map.of("ok", false, "error", msg == null ? e.toString() : msg.lines().findFirst().orElse(msg).strip());
        }
    }
}
