package com.example.oraclelab;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** glossary.json 형식 점검: 용어 중복, 빈 설명, 관련 용어가 실제로 존재하는지 */
class GlossaryCatalogTest {

    @Test
    void glossaryDataIsConsistent() throws Exception {
        GlossaryCatalog c = new GlossaryCatalog(new ObjectMapper());
        c.load();
        assertTrue(c.all().size() >= 50);
        Set<String> names = new HashSet<>();
        for (GlossaryTerm g : c.all()) {
            assertTrue(names.add(g.term()), "용어 중복: " + g.term());
            assertFalse(g.def() == null || g.def().isBlank(), g.term() + " 설명 없음");
            assertFalse(g.category() == null || g.category().isBlank(), g.term() + " 분류 없음");
        }
        for (GlossaryTerm g : c.all()) {
            for (String r : g.related()) assertTrue(names.contains(r), g.term() + " 의 관련 용어가 없음: " + r);
        }
        assertFalse(c.categories().isEmpty());
    }
}
