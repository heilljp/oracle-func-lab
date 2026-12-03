package com.example.oraclelab;

import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.util.List;
import java.util.Map;

/** 모든 화면의 사이드바에 쓰는 카테고리/함수 목록 */
@ControllerAdvice
public class MenuAdvice {

    private final FuncCatalog catalog;
    private final PlsqlCatalog plsql;
    private final TheoryCatalog theory;

    public MenuAdvice(FuncCatalog catalog, PlsqlCatalog plsql, TheoryCatalog theory) {
        this.catalog = catalog;
        this.plsql = plsql;
        this.theory = theory;
    }

    @ModelAttribute("tmenu")
    public Map<String, List<TheoryTopic>> tmenu() {
        return theory.byCategory();
    }

    @ModelAttribute("plmenu")
    public Map<String, List<PlsqlTopic>> plmenu() {
        return plsql.byCategory();
    }

    @ModelAttribute("menu")
    public Map<String, List<FuncDoc>> menu() {
        return catalog.byCategory();
    }
}
