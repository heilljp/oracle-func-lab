package com.example.oraclelab;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.*;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** 검증된 SELECT 문을 읽기 전용으로 실행하고 결과를 문자열 표로 돌려준다. */
@Service
public class SqlRunner {

    public record Result(List<String> columns, List<List<String>> rows, boolean truncated, long elapsedMs) {
    }

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;
    private final int maxRows;
    private final int timeoutSec;

    public SqlRunner(JdbcTemplate jdbc,
                     @Value("${lab.max-rows:200}") int maxRows,
                     @Value("${lab.query-timeout-sec:5}") int timeoutSec) {
        this.jdbc = jdbc;
        this.maxRows = maxRows;
        this.timeoutSec = timeoutSec;
    }

    private volatile Boolean oracle;

    /** 현재 연결된 DB 가 Oracle 인지 (H2 데모 모드와 구분) */
    public boolean isOracle() {
        Boolean o = oracle;
        if (o == null) {
            o = jdbc.execute((ConnectionCallback<Boolean>) con ->
                    con.getMetaData().getDatabaseProductName().toLowerCase(java.util.Locale.ROOT).contains("oracle"));
            oracle = o;
        }
        return o;
    }

    /** @throws IllegalArgumentException 허용되지 않는 SQL / @throws org.springframework.dao.DataAccessException DB 오류 */
    public Result run(String rawSql) {
        String sql = SqlGuard.validate(rawSql);
        long start = System.nanoTime();
        return jdbc.execute((ConnectionCallback<Result>) con -> {
            boolean oldReadOnly = con.isReadOnly();
            try {
                con.setReadOnly(true);
            } catch (SQLException ignored) {
                // 드라이버가 지원하지 않으면 SqlGuard 만으로 보호
            }
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setMaxRows(maxRows + 1);
                ps.setQueryTimeout(timeoutSec);
                try (ResultSet rs = ps.executeQuery()) {
                    ResultSetMetaData md = rs.getMetaData();
                    int n = md.getColumnCount();
                    List<String> cols = new ArrayList<>();
                    for (int i = 1; i <= n; i++) cols.add(md.getColumnLabel(i));
                    List<List<String>> rows = new ArrayList<>();
                    boolean truncated = false;
                    while (rs.next()) {
                        if (rows.size() >= maxRows) {
                            truncated = true;
                            break;
                        }
                        List<String> row = new ArrayList<>(n);
                        for (int i = 1; i <= n; i++) row.add(format(rs, i));
                        rows.add(row);
                    }
                    long ms = (System.nanoTime() - start) / 1_000_000;
                    return new Result(cols, rows, truncated, ms);
                }
            } finally {
                try {
                    con.setReadOnly(oldReadOnly);
                } catch (SQLException ignored) {
                }
            }
        });
    }

    /** Oracle 화면(SQL*Plus 등)과 비슷하게 값을 문자열로 변환. NULL 은 null 로 반환. */
    static String format(ResultSet rs, int i) throws SQLException {
        Object v = rs.getObject(i);
        if (v == null) return null;
        if (v instanceof BigDecimal bd) {
            return bd.signum() == 0 ? "0" : bd.stripTrailingZeros().toPlainString();
        }
        if (v instanceof Timestamp ts) return ts.toLocalDateTime().format(DT);
        if (v instanceof java.sql.Date d) return d.toLocalDate().atStartOfDay().format(DT);
        if (v instanceof java.time.LocalDateTime ldt) return ldt.format(DT);
        if (v instanceof Clob) return rs.getString(i);
        if (v instanceof Double || v instanceof Float) {
            return new BigDecimal(v.toString()).stripTrailingZeros().toPlainString();
        }
        return v.toString();
    }
}
