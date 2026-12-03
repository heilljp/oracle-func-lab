package com.example.oraclelab;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.stream.Collectors;

/** functions.json 을 읽어 메모리에 보관하는 함수 카탈로그  */
@Component
public class FuncCatalog {

    private final ObjectMapper mapper;
    private List<FuncDoc> all = List.of();

    public FuncCatalog(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @PostConstruct
    void load() throws IOException {
        try (InputStream in = new ClassPathResource("functions.json").getInputStream()) {
            all = mapper.readValue(in, new TypeReference<List<FuncDoc>>() {});
        }
    }

    public List<FuncDoc> all() {
        return all;
    }

    /** 카테고리 등장 순서를 유지한 카테고리 → 함수 목록   */
    public Map<String, List<FuncDoc>> byCategory() {
        return all.stream().collect(Collectors.groupingBy(
                FuncDoc::category, LinkedHashMap::new, Collectors.toList()));
    }

    public Optional<FuncDoc> find(String id) {
        return all.stream().filter(f -> f.id().equals(id)).findFirst();
    }

    public List<FuncDoc> search(String q) {
        String key = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) return all;
        return all.stream()
                .filter(f -> f.name().toLowerCase(Locale.ROOT).contains(key)
                        || f.summary().toLowerCase(Locale.ROOT).contains(key)
                        || f.category().contains(key))
                .toList();
    }
}
