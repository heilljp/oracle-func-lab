package com.example.oraclelab;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.sql.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 튜닝 실습 환경 관리 + 시나리오 비교 실행.
 * DDL 은 사용자 입력이 아니라 아래에 고정된 문장만 실행한다 (화이트리스트).
 */
@Service
public class TuningService {

    private static final Pattern LAB_INDEX = Pattern.compile("IDX_[A-Z0-9_]+");

    /** 실습 인덱스 (이름 → 생성문). 이름은 반드시 IDX_ 로 시작 */
    private static final Map<String, String> INDEXES = Map.of(
            "IDX_ORDER_CUST", "CREATE INDEX idx_order_cust ON t_order (cust_id)",
            "IDX_ORDER_DATE", "CREATE INDEX idx_order_date ON t_order (order_date)",
            "IDX_ORDER_COV", "CREATE INDEX idx_order_cov ON t_order (cust_id, order_date)",
            "IDX_CUST_CODE", "CREATE INDEX idx_cust_code ON t_cust (cust_code)",
            "IDX_CUST_NAME", "CREATE INDEX idx_cust_name ON t_cust (cust_name)");

    private static final List<String> SETUP_ORACLE = List.of(
            "CREATE TABLE t_cust AS SELECT LEVEL AS cust_id, 'CUST' || LPAD(LEVEL, 5, '0') AS cust_name, "
                    + "TO_CHAR(LEVEL) AS cust_code, "
                    + "CASE MOD(LEVEL, 5) WHEN 0 THEN 'SEOUL' WHEN 1 THEN 'BUSAN' WHEN 2 THEN 'DAEGU' WHEN 3 THEN 'INCHEON' ELSE 'GWANGJU' END AS city "
                    + "FROM dual CONNECT BY LEVEL <= 10000",
            "CREATE TABLE t_order AS SELECT LEVEL AS order_id, MOD(LEVEL, 10000) + 1 AS cust_id, "
                    + "DATE '2025-01-01' + MOD(LEVEL, 365) AS order_date, "
                    + "CASE MOD(LEVEL, 10) WHEN 0 THEN 'CANCEL' WHEN 1 THEN 'READY' ELSE 'DONE' END AS status, "
                    + "MOD(LEVEL * 7919, 100) * 1000 + 1000 AS amount, RPAD('memo', 60, 'x') AS memo "
                    + "FROM dual CONNECT BY LEVEL <= 200000",
            "ALTER TABLE t_cust ADD CONSTRAINT pk_t_cust PRIMARY KEY (cust_id)",
            "ALTER TABLE t_order ADD CONSTRAINT pk_t_order PRIMARY KEY (order_id)",
            "ALTER TABLE t_order MODIFY (order_date NOT NULL)",
            "BEGIN DBMS_STATS.GATHER_TABLE_STATS(ownname => USER, tabname => 'T_CUST'); "
                    + "DBMS_STATS.GATHER_TABLE_STATS(ownname => USER, tabname => 'T_ORDER'); END;");

    private static final List<String> SETUP_H2 = List.of(
            "CREATE TABLE t_cust AS SELECT X AS cust_id, 'CUST' || LPAD(X, 5, '0') AS cust_name, "
                    + "CAST(X AS VARCHAR(10)) AS cust_code, "
                    + "CASE MOD(X, 5) WHEN 0 THEN 'SEOUL' WHEN 1 THEN 'BUSAN' WHEN 2 THEN 'DAEGU' WHEN 3 THEN 'INCHEON' ELSE 'GWANGJU' END AS city "
                    + "FROM SYSTEM_RANGE(1, 10000)",
            "CREATE TABLE t_order AS SELECT X AS order_id, MOD(X, 10000) + 1 AS cust_id, "
                    + "DATEADD('DAY', MOD(X, 365), DATE '2025-01-01') AS order_date, "
                    + "CASE MOD(X, 10) WHEN 0 THEN 'CANCEL' WHEN 1 THEN 'READY' ELSE 'DONE' END AS status, "
                    + "MOD(X * 7919, 100) * 1000 + 1000 AS amount, RPAD('memo', 60, 'x') AS memo "
                    + "FROM SYSTEM_RANGE(1, 200000)",
            "ALTER TABLE t_cust ALTER COLUMN cust_id SET NOT NULL",
            "ALTER TABLE t_order ALTER COLUMN order_id SET NOT NULL",
            "ALTER TABLE t_cust ADD CONSTRAINT pk_t_cust PRIMARY KEY (cust_id)",
            "ALTER TABLE t_order ADD CONSTRAINT pk_t_order PRIMARY KEY (order_id)",
            "ALTER TABLE t_order ALTER COLUMN order_date SET NOT NULL",
            "ANALYZE TABLE t_cust",
            "ANALYZE TABLE t_order");

    private final JdbcTemplate jdbc;
    private final PlanService plans;
    private final ObjectMapper mapper;
    private List<TuningScenario> scenarios = List.of();

    public TuningService(JdbcTemplate jdbc, PlanService plans, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.plans = plans;
        this.mapper = mapper;
    }

    @PostConstruct
    void load() throws IOException {
        try (InputStream in = new ClassPathResource("tuning.json").getInputStream()) {
            scenarios = mapper.readValue(in, new TypeReference<List<TuningScenario>>() {});
        }
    }

    public List<TuningScenario> scenarios() {
        return scenarios;
    }

    // ---------------- 환경 상태 / 준비 / 초기화 ----------------

    public Map<String, Object> status() {
        return jdbc.execute((ConnectionCallback<Map<String, Object>>) con -> {
            String schema = con.getSchema();
            boolean cust = tableExists(con, schema, "T_CUST");
            boolean order = tableExists(con, schema, "T_ORDER");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ready", cust && order);
            if (cust && order) {
                m.put("orderRows", count(con, "t_order"));
                m.put("custRows", count(con, "t_cust"));
                m.put("indexes", labIndexes(con, schema));
            } else {
                m.put("indexes", List.of());
            }
            return m;
        });
    }

    public synchronized void setup() {
        jdbc.execute((ConnectionCallback<Void>) con -> {
            String schema = con.getSchema();
            if (tableExists(con, schema, "T_CUST") || tableExists(con, schema, "T_ORDER")) {
                throw new IllegalStateException("이미 실습 테이블(T_CUST/T_ORDER)이 있습니다. 필요하면 '초기화' 후 다시 준비하세요.");
            }
            boolean oracle = isOracle(con);
            try {
                for (String ddl : oracle ? SETUP_ORACLE : SETUP_H2) {
                    try (Statement st = con.createStatement()) {
                        st.execute(ddl);
                    }
                }
            } catch (SQLException | RuntimeException e) {
                // 중간에 실패하면 반쯤 만들어진 테이블이 남지 않도록 정리
                dropTables(con, schema, oracle ? " PURGE" : "");
                throw e;
            }
            return null;
        });
    }

    public synchronized void reset() {
        jdbc.execute((ConnectionCallback<Void>) con -> {
            String schema = con.getSchema();
            dropTables(con, schema, isOracle(con) ? " PURGE" : "");
            return null;
        });
    }

    // ---------------- 시나리오 비교 ----------------

    /** @param sqlOverrides 화면에서 사용자가 고친 SQL (없거나 빈 값이면 시나리오 기본 SQL) */
    public synchronized List<Map<String, Object>> compare(String id, List<String> sqlOverrides) {
        TuningScenario sc = scenarios.stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> new NoSuchElementException("없는 시나리오: " + id));
        if (!Boolean.TRUE.equals(status().get("ready"))) {
            throw new IllegalStateException("먼저 '실습 데이터 준비' 버튼으로 T_CUST / T_ORDER 를 만들어 주세요.");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < sc.variants().size(); i++) {
            TuningScenario.Variant v = sc.variants().get(i);
            String sql = sqlOverrides != null && i < sqlOverrides.size() && sqlOverrides.get(i) != null
                    && !sqlOverrides.get(i).isBlank() ? sqlOverrides.get(i) : v.sql();
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("label", v.label());
            r.put("sql", sql);
            r.put("indexes", v.prep());
            try {
                applyIndexes(v.prep());
                r.put("estimated", plans.explain(sql, PlanService.Mode.ESTIMATED, false));
                r.put("actual", plans.explain(sql, PlanService.Mode.ACTUAL, true));
            } catch (Exception e) {
                Throwable t = e instanceof org.springframework.dao.DataAccessException d ? d.getMostSpecificCause() : e;
                String msg = t.getMessage() == null ? t.toString() : t.getMessage();
                r.put("error", msg.lines().findFirst().orElse(msg).strip());
            }
            out.add(r);
        }
        return out;
    }

    /** 실습 인덱스를 모두 지우고, 지정한 인덱스만 만든다. */
    private void applyIndexes(List<String> wanted) {
        jdbc.execute((ConnectionCallback<Void>) con -> {
            String schema = con.getSchema();
            for (String name : labIndexes(con, schema)) {
                if (!LAB_INDEX.matcher(name).matches()) continue;
                try (Statement st = con.createStatement()) {
                    st.execute("DROP INDEX " + name.toLowerCase(Locale.ROOT));
                }
            }
            for (String w : wanted == null ? List.<String>of() : wanted) {
                String ddl = INDEXES.get(w.toUpperCase(Locale.ROOT));
                if (ddl == null) throw new IllegalArgumentException("정의되지 않은 인덱스: " + w);
                try (Statement st = con.createStatement()) {
                    st.execute(ddl);
                }
            }
            return null;
        });
    }

    // ---------------- 메타데이터 도우미 ----------------

    private static void dropTables(Connection con, String schema, String purge) throws SQLException {
        for (String t : List.of("T_ORDER", "T_CUST")) {
            if (tableExists(con, schema, t)) {
                try (Statement st = con.createStatement()) {
                    st.execute("DROP TABLE " + t.toLowerCase(Locale.ROOT) + purge);
                }
            }
        }
    }

    private static boolean isOracle(Connection con) throws SQLException {
        return con.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("oracle");
    }

    private static boolean tableExists(Connection con, String schema, String table) throws SQLException {
        try (ResultSet rs = con.getMetaData().getTables(null, schema, table, new String[]{"TABLE"})) {
            return rs.next();
        }
    }

    private static long count(Connection con, String table) throws SQLException {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static List<String> labIndexes(Connection con, String schema) throws SQLException {
        Set<String> names = new TreeSet<>();
        for (String t : List.of("T_ORDER", "T_CUST")) {
            try (ResultSet rs = con.getMetaData().getIndexInfo(null, schema, t, false, true)) {
                while (rs.next()) {
                    String n = rs.getString("INDEX_NAME");
                    if (n != null && LAB_INDEX.matcher(n).matches()) names.add(n);
                }
            }
        }
        return new ArrayList<>(names);
    }
}
