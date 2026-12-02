package com.example.oraclelab;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** plsql.json 을 읽어 보관하는 PL/SQL 학습 카탈로그 (읽기 전용 데이터) */
@Component
public class PlsqlCatalog {

    /** 퀴즈 한 문제 (주제 id + 번호로 식별) */
    public record Question(String qid, String topicId, String category, String topicTitle, PlsqlTopic.Quiz quiz) {
    }

    private static final String EMP_COPY = """
            BEGIN EXECUTE IMMEDIATE 'DROP TABLE plab_emp PURGE'; EXCEPTION WHEN OTHERS THEN NULL; END;
            /
            CREATE TABLE plab_emp AS SELECT * FROM emp
            /
            """;
    private static final Pattern CREATES = Pattern.compile("(?i)create\\s+(table|sequence)\\s+(plab_\\w+)");

    private final ObjectMapper mapper;
    private List<PlsqlTopic> all = List.of();
    private List<Question> questions = List.of();

    public PlsqlCatalog(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @PostConstruct
    void load() throws IOException {
        try (InputStream in = new ClassPathResource("plsql.json").getInputStream()) {
            all = mapper.readValue(in, new TypeReference<List<PlsqlTopic>>() {});
        }
        List<Question> qs = new ArrayList<>();
        for (PlsqlTopic t : all) {
            for (int i = 0; i < t.quiz().size(); i++) {
                qs.add(new Question(t.id() + ":" + i, t.id(), t.category(), t.title(), t.quiz().get(i)));
            }
        }
        questions = qs;
    }

    public List<PlsqlTopic> all() {
        return all;
    }

    public Map<String, List<PlsqlTopic>> byCategory() {
        return all.stream().collect(Collectors.groupingBy(
                PlsqlTopic::category, LinkedHashMap::new, Collectors.toList()));
    }

    public Optional<PlsqlTopic> find(String id) {
        return all.stream().filter(t -> t.id().equals(id)).findFirst();
    }

    public Optional<Question> randomQuestion(String category, String topicId) {
        List<Question> c = questions.stream()
                .filter(q -> category == null || category.isBlank() || q.category().equals(category))
                .filter(q -> topicId == null || topicId.isBlank() || q.topicId().equals(topicId))
                .toList();
        if (c.isEmpty()) return Optional.empty();
        return Optional.of(c.get(ThreadLocalRandom.current().nextInt(c.size())));
    }

    public Optional<Question> question(String qid) {
        return questions.stream().filter(q -> q.qid().equals(qid)).findFirst();
    }

    /**
     * 실습장에서 그대로 실행할 수 있는 스크립트.
     * EMP 복사본(PLAB_EMP) 준비와, 만들 테이블/시퀀스를 먼저 지우는 문장을 앞에 붙여 반복 실행해도 오류가 나지 않게 한다.
     */
    public String labScript(PlsqlTopic t) {
        StringBuilder sb = new StringBuilder();
        if (t.usesEmp()) sb.append(EMP_COPY);
        Matcher m = CREATES.matcher(t.code());
        Set<String> done = new LinkedHashSet<>();
        while (m.find()) {
            String kind = m.group(1).toUpperCase(Locale.ROOT);
            String name = m.group(2).toLowerCase(Locale.ROOT);
            if (!done.add(kind + name)) continue;
            sb.append("BEGIN EXECUTE IMMEDIATE 'DROP ").append(kind).append(' ').append(name)
                    .append(kind.equals("TABLE") ? " PURGE" : "").append("'; EXCEPTION WHEN OTHERS THEN NULL; END;\n/\n");
        }
        sb.append(t.code());
        return sb.toString();
    }
}
