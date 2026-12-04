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

/** theory.json 을 읽어 보관하는 이론 정리 카탈로그 (읽기 전용 데이터) */
@Component
public class TheoryCatalog {

    private final ObjectMapper mapper;
    private List<TheoryTopic> all = List.of();

    public TheoryCatalog(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @PostConstruct
    void load() throws IOException {
        try (InputStream in = new ClassPathResource("theory.json").getInputStream()) {
            all = mapper.readValue(in, new TypeReference<List<TheoryTopic>>() {});
        }
    }

    public List<TheoryTopic> all() {
        return all;
    }

    /** 파일에 적힌 순서를 유지한 분류별 목록 */
    public Map<String, List<TheoryTopic>> byCategory() {
        return all.stream().collect(Collectors.groupingBy(
                TheoryTopic::category, LinkedHashMap::new, Collectors.toList()));
    }

    public Optional<TheoryTopic> find(String id) {
        return all.stream().filter(t -> t.id().equals(id)).findFirst();
    }

    /** 같은 분류 안에서의 이전/다음 주제 (읽는 순서대로 넘기기용) */
    public Optional<TheoryTopic> neighbor(TheoryTopic t, int delta) {
        List<TheoryTopic> same = all.stream().filter(x -> x.category().equals(t.category())).toList();
        int i = same.indexOf(t) + delta;
        return i >= 0 && i < same.size() ? Optional.of(same.get(i)) : Optional.empty();
    }
}
