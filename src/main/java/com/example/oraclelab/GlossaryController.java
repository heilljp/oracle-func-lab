package com.example.oraclelab;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/** 용어 사전 화면 (검색·분류 필터는 화면에서 처리) */
@Controller
public class GlossaryController {

    private final GlossaryCatalog catalog;

    public GlossaryController(GlossaryCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/glossary")
    public String index(Model model) {
        model.addAttribute("terms", catalog.all());
        model.addAttribute("cats", catalog.categories());
        return "glossary";
    }
}
