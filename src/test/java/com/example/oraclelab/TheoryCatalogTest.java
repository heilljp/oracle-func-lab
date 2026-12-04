package com.example.oraclelab;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** theory.json 의 형식 점검: id 중복, 퀴즈 정답 번호 범위, 빈 내용 */
class TheoryCatalogTest {

    @Test
    void theoryDataIsConsistent() throws Exception {
        TheoryCatalog c = new TheoryCatalog(new ObjectMapper());
        c.load();
        assertFalse(c.all().isEmpty());
        Set<String> ids = new HashSet<>();
        for (TheoryTopic t : c.all()) {
            assertTrue(ids.add(t.id()), "id 중복: " + t.id());
            assertNotNull(t.sections(), t.id());
            assertFalse(t.sections().isEmpty(), t.id() + " 절이 없음");
            for (TheoryTopic.Quiz q : t.quiz()) {
                assertTrue(q.answer() >= 0 && q.answer() < q.choices().size(), t.id() + " 정답 번호 범위 오류: " + q.q());
                assertEquals(q.choices().size(), new HashSet<>(q.choices()).size(), t.id() + " 보기 중복: " + q.q());
                assertFalse(q.explain() == null || q.explain().isBlank(), t.id() + " 해설 없음");
            }
        }
        assertTrue(c.find("norm_3nf").isPresent());
        assertEquals("norm_2nf", c.neighbor(c.find("norm_3nf").get(), -1).get().id());
    }
}
