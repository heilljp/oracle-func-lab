package com.example.oraclelab;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 실행계획 조회.
 * - ESTIMATED : EXPLAIN PLAN + DBMS_XPLAN.DISPLAY       (SQL 을 실행하지 않는 '예상' 계획)
 * - ACTUAL    : STATISTICS_LEVEL=ALL 로 실제 실행 후 DBMS_XPLAN.DISPLAY_CURSOR('ALLSTATS LAST')
 *               (A-Rows, A-Time, Buffers 등 실제 수치 포함. V$ 뷰 조회 권한 필요)
 * Oracle 이 아닌 DB(H2 데모)에서는 EXPLAIN / EXPLAIN ANALYZE 로 대체한다.
 */
@Service
public class PlanService {

    public enum Mode { ESTIMATED, ACTUAL }

    public record Finding(String op, String explain) {
    }

    public record PlanResult(String mode, List<String> lines, Long cost, String planHash,
                             Long elapsedMs, Long rows, List<Finding> findings, String note,
                             List<QueryAdvisor.Advice> advice) {
        PlanResult withAdvice(List<QueryAdvisor.Advice> a) {
            return new PlanResult(mode, lines, cost, planHash, elapsedMs, rows, findings, note, a);
        }
    }

    private static final Map<String, String> GLOSSARY = new LinkedHashMap<>();

    static {
        GLOSSARY.put("TABLE ACCESS FULL", "테이블 전체를 처음부터 끝까지 읽습니다(Full Table Scan). 전체 행 중 일부(대략 5~10% 이하)만 필요하다면 WHERE 컬럼에 인덱스가 있는지, 컬럼을 함수로 가공하거나 형변환시키지 않았는지 확인하세요. 소량 테이블이나 대량 조회에서는 Full Scan 이 오히려 빠를 수 있습니다.");
        GLOSSARY.put("TABLE ACCESS BY INDEX ROWID", "인덱스로 찾은 ROWID 로 테이블 블록을 읽습니다. 건수가 많으면 랜덤 I/O 가 늘어납니다. 필요한 컬럼이 모두 인덱스에 있으면(커버링 인덱스) 이 단계를 없앨 수 있습니다.");
        GLOSSARY.put("INDEX UNIQUE SCAN", "유일(PK/Unique) 인덱스로 정확히 한 건을 찾습니다. 가장 빠른 접근 방식입니다.");
        GLOSSARY.put("INDEX RANGE SCAN", "인덱스에서 조건에 맞는 범위만 읽습니다. 소수의 행을 찾는 조건에서 효율적입니다.");
        GLOSSARY.put("INDEX FULL SCAN", "인덱스 전체를 순서대로 읽습니다. 정렬(ORDER BY) 생략, MIN/MAX, Top-N 에 쓰입니다. 넓은 범위를 끝까지 읽으면 비효율적입니다.");
        GLOSSARY.put("INDEX FAST FULL SCAN", "인덱스를 멀티블록으로 빠르게 전부 읽습니다(정렬 순서 보장 안 됨). 인덱스만으로 COUNT 등을 처리할 때 나옵니다.");
        GLOSSARY.put("INDEX SKIP SCAN", "복합 인덱스의 선행 컬럼 조건이 없을 때 선행 컬럼 값별로 건너뛰며 읽습니다. 선행 컬럼의 값 종류가 적을 때만 유리합니다.");
        GLOSSARY.put("NESTED LOOPS", "앞 집합(Driving)의 각 행마다 뒤 테이블을 반복해서 찾습니다. 앞 집합이 작고 뒤 테이블의 조인 컬럼에 인덱스가 있을 때 좋습니다.");
        GLOSSARY.put("HASH JOIN", "작은 쪽으로 해시 테이블을 만들고 큰 쪽을 훑으며 조인합니다. 대량 데이터 조인에 유리하고 인덱스가 필요 없습니다.");
        GLOSSARY.put("MERGE JOIN", "양쪽을 조인 컬럼으로 정렬한 뒤 병합합니다. 비등치(<, >) 조인이나 이미 정렬된 데이터에서 쓰입니다.");
        GLOSSARY.put("SORT ORDER BY", "ORDER BY 를 위해 정렬합니다. 데이터가 많으면 메모리/디스크 부담이 큽니다. 정렬 컬럼 인덱스가 있으면 생략될 수 있습니다.");
        GLOSSARY.put("SORT AGGREGATE", "GROUP BY 없이 COUNT/SUM 같은 집계를 합니다(실제 정렬은 하지 않고 누적).");
        GLOSSARY.put("SORT GROUP BY", "정렬 방식으로 그룹화합니다.");
        GLOSSARY.put("HASH GROUP BY", "해시 방식으로 그룹화합니다.");
        GLOSSARY.put("SORT UNIQUE", "DISTINCT/UNION 등 중복 제거를 위해 정렬합니다.");
        GLOSSARY.put("STOPKEY", "ROWNUM / FETCH FIRST 건수에 도달하면 읽기를 멈춥니다(Top-N). 정렬 인덱스와 함께 쓰이면 매우 빠릅니다.");
        GLOSSARY.put("VIEW", "인라인 뷰/서브쿼리 결과를 한 단계로 만든 것입니다.");
        GLOSSARY.put("FILTER", "조건을 행마다 검사하거나 서브쿼리를 반복 실행합니다. 건수가 많으면 느릴 수 있습니다.");
        GLOSSARY.put("WINDOW", "분석(윈도우) 함수를 계산합니다.");
    }

    private static final Pattern COST = Pattern.compile("^\\|\\s*0\\s*\\|(?:[^|]*\\|){4}\\s*(\\d+)");
    private static final Pattern HASH = Pattern.compile("Plan hash value:\\s*(\\d+)");

    private final JdbcTemplate jdbc;
    private final QueryAdvisor advisor;
    private final int timeoutSec;
    private final int maxRows;

    public PlanService(JdbcTemplate jdbc, QueryAdvisor advisor,
                       @Value("${lab.tuning-timeout-sec:30}") int timeoutSec,
                       @Value("${lab.max-rows:200}") int maxRows) {
        this.jdbc = jdbc;
        this.advisor = advisor;
        this.timeoutSec = timeoutSec;
        this.maxRows = maxRows;
    }

    /** @param warmup ACTUAL 모드에서 캐시 영향을 줄이기 위해 한 번 먼저 실행해 둘지 */
    public PlanResult explain(String rawSql, Mode mode, boolean warmup) {
        String sql = SqlGuard.validate(rawSql);
        return jdbc.execute((ConnectionCallback<PlanResult>) con -> {
            boolean oracle = con.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("oracle");
            PlanResult r = !oracle ? explainGeneric(con, sql, mode)
                    : mode == Mode.ESTIMATED ? estimatedOracle(con, sql) : actualOracle(con, sql, warmup);
            return r.withAdvice(advisor.analyze(con, sql, r.lines(), mode == Mode.ACTUAL));
        });
    }

    // ---------------- Oracle ----------------

    private PlanResult estimatedOracle(Connection con, String sql) throws SQLException {
        String sid = "LAB" + Long.toString(System.nanoTime(), 36).toUpperCase(Locale.ROOT);
        try (Statement st = con.createStatement()) {
            st.execute("EXPLAIN PLAN SET STATEMENT_ID = '" + sid + "' FOR " + sql);
            List<String> lines = queryLines(con,
                    "SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY('PLAN_TABLE', '" + sid + "', 'TYPICAL'))");
            return build(Mode.ESTIMATED, lines, null, null, null);
        } finally {
            try (Statement st = con.createStatement()) {
                st.execute("DELETE FROM plan_table WHERE statement_id = '" + sid + "'");
            } catch (SQLException ignored) {
            }
        }
    }

    private PlanResult actualOracle(Connection con, String sql, boolean warmup) throws SQLException {
        try (Statement st = con.createStatement()) {
            st.execute("ALTER SESSION SET STATISTICS_LEVEL = ALL");
        }
        try {
            if (warmup) consume(con, sql);
            long t0 = System.nanoTime();
            long rows = consume(con, sql);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            List<String> lines = queryLines(con,
                    "SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY_CURSOR(NULL, NULL, 'ALLSTATS LAST'))");
            String note = null;
            String joined = String.join("\n", lines).toLowerCase(Locale.ROOT);
            if (joined.contains("cannot fetch plan") || joined.contains("insufficient privilege")
                    || joined.contains("cannot access") || lines.isEmpty()) {
                note = "실제 실행계획을 읽을 권한이 없습니다. DBA 계정(SYSTEM 등)으로 다음을 실행한 뒤 다시 시도하세요:  "
                        + "GRANT SELECT_CATALOG_ROLE TO " + currentUser(con) + ";";
            }
            return build(Mode.ACTUAL, lines, ms, rows, note);
        } finally {
            try (Statement st = con.createStatement()) {
                st.execute("ALTER SESSION SET STATISTICS_LEVEL = TYPICAL");
            } catch (SQLException ignored) {
            }
        }
    }

    private long consume(Connection con, String sql) throws SQLException {
        long n = 0;
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setQueryTimeout(timeoutSec);
            ps.setFetchSize(1000);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) n++;
            }
        }
        return n;
    }

    private String currentUser(Connection con) {
        try {
            String s = con.getSchema();
            return s == null ? "학습용_계정" : s;
        } catch (SQLException e) {
            return "학습용_계정";
        }
    }

    // ---------------- H2 등 (데모용) ----------------

    private PlanResult explainGeneric(Connection con, String sql, Mode mode) throws SQLException {
        String prefix = mode == Mode.ACTUAL ? "EXPLAIN ANALYZE " : "EXPLAIN ";
        long t0 = System.nanoTime();
        List<String> lines = new ArrayList<>();
        try (Statement st = con.createStatement()) {
            st.setQueryTimeout(timeoutSec);
            try (ResultSet rs = st.executeQuery(prefix + sql)) {
                while (rs.next()) {
                    for (String l : rs.getString(1).split("\\R")) lines.add(l);
                }
            }
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        PlanResult base = build(mode, lines, mode == Mode.ACTUAL ? ms : null, null,
                "H2 데모 모드입니다. 출력 형식과 연산 이름이 Oracle(DBMS_XPLAN)과 다릅니다. 실제 학습은 Oracle 에 연결해서 하세요.");
        return base;
    }

    // ---------------- AUTOTRACE ----------------

    /** SQL*Plus 의 SET AUTOTRACE 와 같은 구성: 결과(선택) + 실행계획 + 실행 통계 */
    public record AutotraceResult(PlanResult plan, Map<String, Long> stats, long rowsProcessed, long elapsedMs,
                                  SqlRunner.Result result, String note) {
    }

    /** SQL*Plus AUTOTRACE 통계 항목 (표시 순서) */
    private static final List<String> STAT_NAMES = List.of("recursive calls", "db block gets", "consistent gets",
            "physical reads", "redo size", "bytes sent via SQL*Net to client",
            "bytes received via SQL*Net from client", "SQL*Net roundtrips to/from client",
            "sorts (memory)", "sorts (disk)");

    /**
     * 실행계획은 EXPLAIN PLAN(예상)으로, 통계는 V$MYSTAT 의 실행 전/후 차이로 구한다.
     * SQL*Plus 의 기본 arraysize(15)와 같게 15행씩 가져와서 round trip 수도 비슷하게 나온다.
     *
     * @param showRows false 면 SQL*Plus 의 TRACEONLY 처럼 결과 행은 화면에 보내지 않는다(그래도 끝까지 가져와 통계는 잡힌다).
     */
    public AutotraceResult autotrace(String rawSql, boolean showRows) {
        String sql = SqlGuard.validate(rawSql);
        return jdbc.execute((ConnectionCallback<AutotraceResult>) con -> {
            boolean oracle = con.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("oracle");
            PlanResult plan = oracle ? estimatedOracle(con, sql) : explainGeneric(con, sql, Mode.ESTIMATED);
            plan = plan.withAdvice(advisor.analyze(con, sql, plan.lines(), false));

            Map<String, Long> before = null;
            String note = null;
            if (oracle) {
                try {
                    before = snapshot(con);
                } catch (SQLException e) {
                    throw new IllegalStateException("AUTOTRACE 통계(V$MYSTAT, V$STATNAME)를 읽을 권한이 없습니다. DBA 계정으로 실행하세요:  "
                            + "GRANT SELECT_CATALOG_ROLE TO " + currentUser(con) + ";   (부여 후 앱 재시작)");
                }
            }

            long t0 = System.nanoTime();
            List<String> columns = new ArrayList<>();
            List<List<String>> rows = new ArrayList<>();
            boolean truncated = false;
            long n = 0;
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setQueryTimeout(timeoutSec);
                ps.setFetchSize(15);
                try (ResultSet rs = ps.executeQuery()) {
                    ResultSetMetaData md = rs.getMetaData();
                    int cols = md.getColumnCount();
                    for (int i = 1; i <= cols; i++) columns.add(md.getColumnLabel(i));
                    while (rs.next()) {
                        n++;
                        if (!showRows) continue;
                        if (rows.size() >= maxRows) {
                            truncated = true;
                            continue;
                        }
                        List<String> row = new ArrayList<>(cols);
                        for (int i = 1; i <= cols; i++) row.add(SqlRunner.format(rs, i));
                        rows.add(row);
                    }
                }
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;

            Map<String, Long> stats = new LinkedHashMap<>();
            if (oracle) {
                Map<String, Long> after = snapshot(con);
                for (String name : STAT_NAMES) stats.put(name, Math.max(0, after.get(name) - before.get(name)));
            } else {
                note = "H2 데모 모드: 세션 통계(consistent gets 등)는 Oracle 에서만 제공됩니다.";
            }
            stats.put("rows processed", n);
            SqlRunner.Result result = showRows ? new SqlRunner.Result(columns, rows, truncated, ms) : null;
            return new AutotraceResult(plan, stats, n, ms, result, note);
        });
    }

    private Map<String, Long> snapshot(Connection con) throws SQLException {
        Map<String, Long> m = new LinkedHashMap<>();
        for (String name : STAT_NAMES) m.put(name, 0L);
        String in = String.join(", ", STAT_NAMES.stream().map(x -> "'" + x + "'").toList());
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT sn.name, ms.value FROM v$mystat ms JOIN v$statname sn ON ms.statistic# = sn.statistic# "
                        + "WHERE sn.name IN (" + in + ")")) {
            while (rs.next()) m.put(rs.getString(1), rs.getLong(2));
        }
        return m;
    }

    // ---------------- 권한 점검 ----------------

    /** 실제 실행계획 / 튜닝 실습에 필요한 권한을 항목별로 점검한다. (각 항목은 독립적으로 시도) */
    public List<Map<String, Object>> checkPrivileges() {
        return jdbc.execute((ConnectionCallback<List<Map<String, Object>>>) con -> {
            List<Map<String, Object>> out = new ArrayList<>();
            boolean oracle = con.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("oracle");
            if (!oracle) {
                out.add(item("DB 종류", false, "Oracle 이 아닌 DB(H2 데모)에 연결되어 있어 점검할 수 없습니다. Oracle 접속 정보로 앱을 실행하세요."));
                return out;
            }
            String user = con.getSchema();
            out.add(item("접속 계정", true, user));

            String grantErr = tryQuery(con, "SELECT 1 FROM user_role_privs WHERE granted_role = 'SELECT_CATALOG_ROLE' AND ROWNUM = 1");
            boolean granted = grantErr == null && hasRow(con, "SELECT 1 FROM user_role_privs WHERE granted_role = 'SELECT_CATALOG_ROLE' AND ROWNUM = 1");
            boolean active = hasRow(con, "SELECT 1 FROM session_roles WHERE role = 'SELECT_CATALOG_ROLE' AND ROWNUM = 1");
            out.add(item("SELECT_CATALOG_ROLE 부여", granted || active,
                    granted || active ? "부여되어 있습니다." : "부여되지 않았습니다. DBA 계정으로 GRANT SELECT_CATALOG_ROLE TO " + user + "; 를 실행하세요."));
            if (granted && !active) {
                out.add(item("현재 연결에 적용", false,
                        "역할은 부여됐지만 이 앱의 DB 연결에는 아직 적용되지 않았습니다. 앱을 재시작하면 새 연결에 적용됩니다."));
            } else {
                out.add(item("현재 연결에 적용", active, active ? "이 앱의 연결에서 역할이 활성화되어 있습니다." : "역할이 활성화되어 있지 않습니다."));
            }

            for (String v : List.of("V$SESSION", "V$SQL", "V$SQL_PLAN", "V$SQL_PLAN_STATISTICS_ALL")) {
                String err = tryQuery(con, "SELECT 1 FROM " + v + " WHERE 1 = 0");
                out.add(item(v + " 조회 (실제 실행계획용)", err == null, err == null ? "조회 가능" : err));
            }
            for (String v : List.of("V$MYSTAT", "V$STATNAME")) {
                String err = tryQuery(con, "SELECT 1 FROM " + v + " WHERE 1 = 0");
                out.add(item(v + " 조회 (AUTOTRACE 통계용)", err == null, err == null ? "조회 가능" : err));
            }
            String pt = tryQuery(con, "SELECT 1 FROM plan_table WHERE 1 = 0");
            out.add(item("PLAN_TABLE (예상 실행계획용)", pt == null, pt == null ? "사용 가능" : pt));
            boolean ct = hasRow(con, "SELECT 1 FROM session_privs WHERE privilege = 'CREATE TABLE' AND ROWNUM = 1");
            out.add(item("CREATE TABLE 권한 (튜닝 실습 데이터용)", ct, ct ? "있음" : "없음 — 튜닝 실습 데이터 준비에 필요합니다."));
            return out;
        });
    }

    private static Map<String, Object> item(String name, boolean ok, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("ok", ok);
        m.put("detail", detail);
        return m;
    }

    /** 실행해서 성공하면 null, 실패하면 첫 줄 오류 메시지 */
    private static String tryQuery(Connection con, String sql) {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return null;
        } catch (SQLException e) {
            String m = e.getMessage() == null ? e.toString() : e.getMessage();
            return m.lines().findFirst().orElse(m).strip();
        }
    }

    private static boolean hasRow(Connection con, String sql) {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next();
        } catch (SQLException e) {
            return false;
        }
    }

    // ---------------- 공통 ----------------

    private List<String> queryLines(Connection con, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                String s = rs.getString(1);
                out.add(s == null ? "" : s);
            }
        }
        while (!out.isEmpty() && out.get(out.size() - 1).isBlank()) out.remove(out.size() - 1);
        return out;
    }

    private PlanResult build(Mode mode, List<String> lines, Long elapsedMs, Long rows, String note) {
        Long cost = null;
        String hash = null;
        for (String l : lines) {
            Matcher h = HASH.matcher(l);
            if (hash == null && h.find()) hash = h.group(1);
            Matcher c = COST.matcher(l);
            if (cost == null && c.find()) cost = Long.parseLong(c.group(1));
        }
        String text = String.join("\n", lines);
        List<Finding> findings = new ArrayList<>();
        for (var e : GLOSSARY.entrySet()) {
            if (text.contains(e.getKey())) findings.add(new Finding(e.getKey(), e.getValue()));
        }
        return new PlanResult(mode.name(), lines, cost, hash, elapsedMs, rows, findings, note, List.of());
    }
}
