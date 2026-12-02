package com.example.oraclelab;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.util.*;

/**
 * PL/SQL 실습장 실행기 (Oracle 전용).
 * 한 번의 실행은 하나의 DB 세션에서 순서대로 진행되며, 첫 오류에서 멈춘다.
 * DBMS_OUTPUT 은 문장마다 비워서 각 문장의 결과에 붙여 준다.
 */
@Service
public class PlsqlLabService {

    public record UnitResult(int no, String kind, String sql, boolean ok, String message, List<String> output,
                             List<String> columns, List<List<String>> rows, boolean truncated,
                             List<String> compileErrors, long elapsedMs) {
    }

    private static final List<String> NEEDED_PRIVS = List.of(
            "CREATE TABLE", "CREATE PROCEDURE", "CREATE TRIGGER", "CREATE SEQUENCE", "CREATE VIEW");

    private final JdbcTemplate jdbc;
    private final SqlRunner runner;
    private final int timeoutSec;
    private final int maxRows;

    public PlsqlLabService(JdbcTemplate jdbc, SqlRunner runner,
                           @Value("${lab.plsql-timeout-sec:10}") int timeoutSec,
                           @Value("${lab.max-rows:200}") int maxRows) {
        this.jdbc = jdbc;
        this.runner = runner;
        this.timeoutSec = timeoutSec;
        this.maxRows = maxRows;
    }

    private void requireOracle() {
        if (!runner.isOracle()) {
            throw new IllegalStateException("PL/SQL 실습은 실제 Oracle DB 에 연결했을 때만 사용할 수 있습니다 (H2 데모 모드에서는 PL/SQL 을 실행할 수 없습니다). "
                    + "문법 검사만 하려면 [검증만] 버튼을 쓰세요.");
        }
    }

    /** 실행하지 않고 검증/분류만 한다 (H2 에서도 동작) */
    public List<Map<String, Object>> dryRun(String script) {
        List<Map<String, Object>> out = new ArrayList<>();
        int i = 1;
        for (PlsqlGuard.Unit u : PlsqlGuard.parse(script)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("no", i++);
            m.put("kind", u.kind().name());
            m.put("sql", u.sql());
            out.add(m);
        }
        return out;
    }

    public List<UnitResult> run(String script) {
        List<PlsqlGuard.Unit> units = PlsqlGuard.parse(script);
        requireOracle();
        return jdbc.execute((ConnectionCallback<List<UnitResult>>) con -> {
            List<UnitResult> results = new ArrayList<>();
            try (CallableStatement en = con.prepareCall("BEGIN DBMS_OUTPUT.ENABLE(1000000); END;")) {
                en.execute();
            }
            try {
                int no = 0;
                for (PlsqlGuard.Unit u : units) {
                    no++;
                    UnitResult r = runUnit(con, no, u);
                    results.add(r);
                    if (!r.ok()) break;
                }
            } finally {
                try (CallableStatement dis = con.prepareCall("BEGIN DBMS_OUTPUT.DISABLE; END;")) {
                    dis.execute();
                } catch (SQLException ignored) {
                }
            }
            return results;
        });
    }

    private UnitResult runUnit(Connection con, int no, PlsqlGuard.Unit u) {
        long t0 = System.nanoTime();
        String message;
        List<String> columns = List.of();
        List<List<String>> rows = List.of();
        boolean truncated = false;
        List<String> compile = List.of();
        boolean ok = true;
        try (Statement st = con.createStatement()) {
            st.setQueryTimeout(timeoutSec);
            switch (u.kind()) {
                case QUERY -> {
                    st.setMaxRows(maxRows + 1);
                    try (ResultSet rs = st.executeQuery(u.sql())) {
                        ResultSetMetaData md = rs.getMetaData();
                        int n = md.getColumnCount();
                        List<String> cols = new ArrayList<>();
                        for (int i = 1; i <= n; i++) cols.add(md.getColumnLabel(i));
                        List<List<String>> data = new ArrayList<>();
                        while (rs.next()) {
                            if (data.size() >= maxRows) {
                                truncated = true;
                                break;
                            }
                            List<String> row = new ArrayList<>(n);
                            for (int i = 1; i <= n; i++) row.add(SqlRunner.format(rs, i));
                            data.add(row);
                        }
                        columns = cols;
                        rows = data;
                        message = data.size() + "행이 조회되었습니다" + (truncated ? " (처음 " + maxRows + "행만 표시)" : "") + ".";
                    }
                }
                case DML -> message = st.executeUpdate(u.sql()) + "행이 처리되었습니다.";
                case DDL -> {
                    st.execute(u.sql());
                    message = "실행되었습니다.";
                }
                case TCL -> {
                    st.execute(u.sql());
                    message = "처리되었습니다.";
                }
                case CALL -> {
                    st.execute(u.sql());
                    message = "호출되었습니다.";
                }
                case BLOCK -> {
                    st.execute(u.sql());
                    message = "PL/SQL 블록이 정상적으로 실행되었습니다.";
                }
                case CREATE_UNIT -> {
                    st.execute(u.sql());
                    compile = compileErrors(con, u.objType(), u.objName());
                    if (compile.isEmpty()) {
                        message = u.objType() + " " + u.objName() + " 이(가) 생성/컴파일되었습니다.";
                    } else {
                        ok = false;
                        message = u.objType() + " " + u.objName() + " 이(가) 컴파일 오류와 함께 생성되었습니다. 아래 오류를 고쳐서 다시 실행하세요.";
                    }
                }
                default -> throw new IllegalStateException();
            }
        } catch (SQLException e) {
            ok = false;
            message = clip(e.getMessage());
        }
        List<String> output = drainOutput(con);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        String sql = u.sql().length() > 400 ? u.sql().substring(0, 400) + " …" : u.sql();
        return new UnitResult(no, u.kind().name(), sql, ok, message, output, columns, rows, truncated, compile, ms);
    }

    private static String clip(String s) {
        if (s == null) return "알 수 없는 오류";
        s = s.strip();
        return s.length() > 800 ? s.substring(0, 800) + " …" : s;
    }

    private List<String> compileErrors(Connection con, String type, String name) throws SQLException {
        List<String> errs = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT line, position, text FROM user_errors WHERE name = ? AND type = ? ORDER BY sequence")) {
            ps.setString(1, name);
            ps.setString(2, type);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    errs.add("줄 " + rs.getInt(1) + ", 칸 " + rs.getInt(2) + ": " + rs.getString(3));
                }
            }
        }
        return errs;
    }

    /** DBMS_OUTPUT 버퍼의 내용을 모두 꺼낸다 (최대 1000줄). */
    private List<String> drainOutput(Connection con) {
        List<String> lines = new ArrayList<>();
        try (CallableStatement cs = con.prepareCall("{call DBMS_OUTPUT.GET_LINE(?, ?)}")) {
            cs.registerOutParameter(1, Types.VARCHAR);
            cs.registerOutParameter(2, Types.INTEGER);
            while (lines.size() < 1000) {
                cs.execute();
                if (cs.getInt(2) != 0) break;
                String line = cs.getString(1);
                lines.add(line == null ? "" : line);
            }
        } catch (SQLException ignored) {
            // 출력이 꺼져 있거나 가져올 수 없으면 출력 없음으로 처리
        }
        return lines;
    }

    // ---------------- 실습 객체 관리 ----------------

    public List<Map<String, String>> objects() {
        requireOracle();
        return jdbc.query("SELECT object_type, object_name, status FROM user_objects "
                        + "WHERE object_name LIKE 'PLAB\\_%' ESCAPE '\\' AND object_type IN "
                        + "('TABLE','VIEW','SEQUENCE','PROCEDURE','FUNCTION','PACKAGE','PACKAGE BODY','TRIGGER') "
                        + "ORDER BY object_type, object_name",
                (rs, i) -> Map.of("type", rs.getString(1), "name", rs.getString(2), "status", rs.getString(3)));
    }

    /** PLAB_ 로 시작하는 모든 실습 객체를 지운다. 지운 객체 목록을 돌려준다. */
    public List<String> reset() {
        requireOracle();
        List<Map<String, String>> objs = objects();
        List<String> dropped = new ArrayList<>();
        List<String> order = List.of("TRIGGER", "PACKAGE", "PROCEDURE", "FUNCTION", "VIEW", "TABLE", "SEQUENCE");
        for (String type : order) {
            for (Map<String, String> o : objs) {
                if (!o.get("type").equals(type)) continue;
                String name = o.get("name");
                if (!name.matches("PLAB_[A-Z0-9_$#]*")) continue;
                String sql = "DROP " + type + " " + name + (type.equals("TABLE") ? " CASCADE CONSTRAINTS PURGE" : "");
                try {
                    jdbc.execute(sql);
                    dropped.add(type + " " + name);
                } catch (Exception e) {
                    dropped.add(type + " " + name + " (삭제 실패: " + e.getMessage().split("\n")[0] + ")");
                }
            }
        }
        return dropped;
    }

    /** PL/SQL 실습에 필요한 시스템 권한 점검 */
    public List<Map<String, Object>> checkPrivileges() {
        requireOracle();
        Set<String> have = new HashSet<>(jdbc.queryForList("SELECT privilege FROM session_privs", String.class));
        List<Map<String, Object>> out = new ArrayList<>();
        for (String p : NEEDED_PRIVS) {
            Map<String, Object> m = new LinkedHashMap<>();
            boolean ok = have.contains(p);
            m.put("name", p);
            m.put("ok", ok);
            m.put("detail", ok ? "있음" : "없음 → DBA 에서 GRANT " + p + " TO <계정>;");
            out.add(m);
        }
        return out;
    }
}
