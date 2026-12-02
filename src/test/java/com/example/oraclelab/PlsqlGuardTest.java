package com.example.oraclelab;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlsqlGuardTest {

    private static void blocked(String script, String... reasonParts) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> PlsqlGuard.parse(script), script);
        for (String part : reasonParts) assertTrue(e.getMessage().toLowerCase().contains(part.toLowerCase()), e.getMessage());
    }

    @Test
    void 학습_카탈로그의_모든_예제_스크립트는_안전_검사를_통과한다() throws Exception {
        PlsqlCatalog catalog = new PlsqlCatalog(new ObjectMapper());
        catalog.load();
        assertFalse(catalog.all().isEmpty());
        for (PlsqlTopic t : catalog.all()) {
            List<PlsqlGuard.Unit> units = assertDoesNotThrow(() -> PlsqlGuard.parse(catalog.labScript(t)), t.id());
            assertFalse(units.isEmpty(), t.id());
        }
    }

    @Test
    void 실행_단위를_올바르게_나눈다() {
        List<PlsqlGuard.Unit> u = PlsqlGuard.parse("""
                CREATE TABLE plab_t (id NUMBER);
                INSERT INTO plab_t VALUES (1);
                INSERT INTO plab_t VALUES (2)
                /
                CREATE OR REPLACE PROCEDURE plab_p AS
                BEGIN
                  UPDATE plab_t SET id = 3;
                  NULL;
                END;
                /
                BEGIN plab_p; END;
                /
                SELECT * FROM plab_t
                """);
        assertEquals(List.of(PlsqlGuard.Kind.DDL, PlsqlGuard.Kind.DML, PlsqlGuard.Kind.DML,
                PlsqlGuard.Kind.CREATE_UNIT, PlsqlGuard.Kind.BLOCK, PlsqlGuard.Kind.QUERY),
                u.stream().map(PlsqlGuard.Unit::kind).toList());
        assertEquals("PROCEDURE", u.get(3).objType());
        assertEquals("PLAB_P", u.get(3).objName());
    }

    @Test
    void 원본_테이블_변경은_차단한다() {
        blocked("DELETE FROM emp", "EMP");
        blocked("UPDATE emp SET sal = 0", "EMP");
        blocked("INSERT INTO dept VALUES (50,'X','Y')", "DEPT");
        blocked("DROP TABLE emp", "EMP");
        blocked("TRUNCATE TABLE emp", "EMP");
        blocked("BEGIN DELETE FROM emp; END;\n/", "EMP");
        blocked("BEGIN EXECUTE IMMEDIATE 'DROP TABLE emp'; END;\n/", "EMP");
        blocked("CREATE TABLE emp2 (a NUMBER)", "EMP2");
        blocked("CREATE OR REPLACE TRIGGER plab_t1 BEFORE UPDATE ON emp BEGIN NULL; END;\n/", "EMP");
        blocked("INSERT INTO sqlp.plab_t VALUES (1)", "SQLP.PLAB_T");
    }

    @Test
    void 위험한_구문은_차단한다() {
        blocked("GRANT DBA TO scott", "grant");
        blocked("ALTER SESSION SET sql_trace = TRUE", "alter");
        blocked("BEGIN DBMS_LOCK.SLEEP(100); END;\n/", "dbms_lock");
        blocked("BEGIN UTL_FILE.FOPEN('X','a','w'); END;\n/", "utl_file");
        blocked("SELECT * FROM dba_users", "dba_users");
        blocked("SELECT * FROM v$session", "v$session");
        blocked("CREATE USER hack IDENTIFIED BY x", "create user");
        blocked("CREATE SYNONYM plab_s FOR emp", "synonym");
        blocked("BEGIN EXECUTE IMMEDIATE 'DROP TABLE plab_' || 'x'; END;\n/", "EXECUTE IMMEDIATE");
        blocked("DECLARE s VARCHAR2(100) := 'x'; BEGIN EXECUTE IMMEDIATE s; END;\n/", "EXECUTE IMMEDIATE");
        blocked("DECLARE c SYS_REFCURSOR; s VARCHAR2(10); BEGIN OPEN c FOR s; END;\n/", "OPEN");
        blocked("BEGIN EXECUTE IMMEDIATE q'[DROP TABLE emp]'; END;\n/", "q'");
        blocked("SET SERVEROUTPUT ON", "SET");
        blocked("EXEC plab_p", "EXEC");
        blocked("CALL other_proc(1)", "OTHER_PROC");
    }

    @Test
    void 허용되어야_하는_구문() {
        assertDoesNotThrow(() -> PlsqlGuard.parse("SELECT ename FROM emp WHERE empno = 7369 FOR UPDATE"));
        assertDoesNotThrow(() -> PlsqlGuard.parse("CALL plab_p(1)"));
        assertDoesNotThrow(() -> PlsqlGuard.parse("DECLARE CURSOR c IS SELECT ename FROM emp FOR UPDATE OF sal; BEGIN NULL; END;\n/"));
        assertDoesNotThrow(() -> PlsqlGuard.parse("""
                CREATE OR REPLACE TRIGGER plab_t1
                BEFORE INSERT OR UPDATE OR DELETE ON plab_emp
                FOR EACH ROW
                BEGIN
                  IF INSERTING THEN NULL; ELSIF UPDATING THEN NULL; ELSIF DELETING THEN NULL; END IF;
                END;
                /"""));
        assertDoesNotThrow(() -> PlsqlGuard.parse("BEGIN DBMS_OUTPUT.PUT_LINE('-- 주석 아님; 문자열'); END;\n/"));
        assertDoesNotThrow(() -> PlsqlGuard.parse("-- 주석\nSELECT /* 설명 */ 1 FROM dual"));
        assertDoesNotThrow(() -> PlsqlGuard.parse("SELECT /*+ INDEX(e) */ ename FROM emp e"));
        assertDoesNotThrow(() -> PlsqlGuard.parse("DROP TABLE plab_t PURGE"));
        assertDoesNotThrow(() -> PlsqlGuard.parse("DROP PACKAGE BODY plab_pkg"));
        assertDoesNotThrow(() -> PlsqlGuard.parse("CREATE UNIQUE INDEX plab_ix ON plab_t(id)"));
        assertDoesNotThrow(() -> PlsqlGuard.parse("BEGIN v.DELETE; v.DELETE(1); END;\n/"));
    }

    @Test
    void 입력_크기와_빈_입력을_검사한다() {
        blocked("   ", "입력");
        blocked("SELECT 1 FROM dual\n".repeat(2000), "너무 깁니다");
        blocked("SELECT 1 FROM dual;\n".repeat(41), "최대 40");
    }
}
