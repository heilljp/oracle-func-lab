package com.example.oraclelab;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.NoSuchElementException;

/** 이론 정리 (읽기 + 주제별 확인 퀴즈) */
@Controller
public class TheoryController {

    private final TheoryCatalog catalog;

    public TheoryController(TheoryCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/theory")
    public String index(Model model) {
        model.addAttribute("total", catalog.all().size());
        return "theory";
    }

    @GetMapping("/theory/{id}")
    public String topic(@PathVariable String id, Model model) {
        TheoryTopic t = catalog.find(id).orElseThrow(() -> new NoSuchElementException("없는 주제: " + id));
        model.addAttribute("t", t);
        model.addAttribute("prev", catalog.neighbor(t, -1).orElse(null));
        model.addAttribute("next", catalog.neighbor(t, 1).orElse(null));
        return "theory-topic";
    }
}
