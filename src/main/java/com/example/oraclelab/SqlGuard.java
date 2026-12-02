package com.example.oraclelab;

import java.util.regex.Pattern;

/**
 * 학습용 SQL 실행기의 안전장치. SELECT / WITH 조회문만 허용한다.
 * (DB 계정 자체도 조회 권한만 가진 학습용 계정을 쓰는 것을 권장)
 */
public final class SqlGuard {

    private static final Pattern START = Pattern.compile("^(select|with)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FORBIDDEN = Pattern.compile(
            "\\b(insert|update|delete|merge|drop|alter|create|truncate|grant|revoke|execute|exec|call|"
                    + "commit|rollback|savepoint|lock|into|begin|declare|rename|comment|flashback|audit)\\b"
                    + "|for\\s+update|\\bdbms_\\w*|\\butl_\\w*|\\bsys\\.|\\bdba_\\w*|\\bv\\$\\w*|\\bgv\\$\\w*",
            Pattern.CASE_INSENSITIVE);

    private SqlGuard() {
    }

    /** 검증을 통과하면 끝의 세미콜론을 제거한 SQL 을, 아니면 IllegalArgumentException 을 던진다. */
    public static String validate(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("SQL 을 입력하세요.");
        }
        String sql = raw.strip();
        while (sql.endsWith(";")) {
            sql = sql.substring(0, sql.length() - 1).stripTrailing();
        }
        if (sql.length() > 4000) {
            throw new IllegalArgumentException("SQL 이 너무 깁니다 (최대 4000자).");
        }
        // 문자열 리터럴과 주석을 지운 뒤 검사 (예: SELECT 'update' FROM dual 은 허용)
        String stripped = sql.replaceAll("'(?:[^']|'')*'", "''")
                .replaceAll("--[^\\n]*", " ")
                .replaceAll("/\\*.*?\\*/", " ");
        if (stripped.contains(";")) {
            throw new IllegalArgumentException("한 번에 하나의 SQL 만 실행할 수 있습니다.");
        }
        if (!START.matcher(stripped.strip()).find()) {
            throw new IllegalArgumentException("SELECT 또는 WITH 로 시작하는 조회문만 실행할 수 있습니다.");
        }
        var m = FORBIDDEN.matcher(stripped);
        if (m.find()) {
            throw new IllegalArgumentException("학습용 실행기에서는 사용할 수 없는 구문입니다: " + m.group().trim());
        }
        return sql;
    }
}
