package com.example.oraclelab;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.text.Collator;
import java.util.*;
import java.util.stream.Collectors;

/** glossary.json 을 읽어 가나다 순으로 보관하는 용어 사전 (읽기 전용 데이터) */
@Component
public class GlossaryCatalog {

    private final ObjectMapper mapper;
    private List<GlossaryTerm> all = List.of();

    public GlossaryCatalog(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @PostConstruct
    void load() throws IOException {
        try (InputStream in = new ClassPathResource("glossary.json").getInputStream()) {
            List<GlossaryTerm> list = new ArrayList<>(mapper.readValue(in, new TypeReference<List<GlossaryTerm>>() {}));
            Collator ko = Collator.getInstance(Locale.KOREAN);
            list.sort(Comparator.comparing(GlossaryTerm::term, ko));
            all = list;
        }
    }

    public List<GlossaryTerm> all() {
        return all;
    }

    /** 파일에 처음 등장한 순서가 아니라 가나다 순 목록에서의 분류 목록 (분류는 이름순) */
    public List<String> categories() {
        return all.stream().map(GlossaryTerm::category).distinct().sorted(Collator.getInstance(Locale.KOREAN)).collect(Collectors.toList());
    }
}
