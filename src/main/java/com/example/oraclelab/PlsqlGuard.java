package com.example.oraclelab;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PL/SQL 실습장의 안전장치.
 * <ul>
 *   <li>스크립트를 실행 단위로 나눈다 ({@code /} 만 있는 줄 = 구분자, 일반 SQL 은 세미콜론으로도 구분)</li>
 *   <li>데이터를 바꾸거나 객체를 만들/지우는 대상은 모두 {@code PLAB_} 로 시작하는 이름만 허용한다
 *       (EMP, DEPT 같은 원본 테이블은 읽기만 가능)</li>
 *   <li>GRANT/ALTER, DBMS_OUTPUT·DBMS_RANDOM 이외의 DBMS_*, UTL_*, 딕셔너리/성능 뷰, 문자열 연결로 만든 동적 SQL 은 차단한다</li>
 * </ul>
 * 이 검사는 정규식 기반의 학습용 방어선이며, 보안 경계가 아닙니다. 반드시 권한이 제한된 학습용 계정을 쓰세요.
 */
public final class PlsqlGuard {

    public enum Kind { QUERY, DML, DDL, TCL, CALL, BLOCK, CREATE_UNIT }

    /** objType/objName 은 CREATE_UNIT 일 때만 채워진다 (컴파일 오류 조회용). */
    public record Unit(String sql, Kind kind, String objType, String objName) {
    }

    static final int MAX_LEN = 20000;
    static final int MAX_UNITS = 40;
    private static final int CI = Pattern.CASE_INSENSITIVE;

    private static final Pattern SLASH_LINE = Pattern.compile("(?m)^[ \\t]*/[ \\t]*$");
    private static final Pattern UNIT_START = Pattern.compile(
            "^(?:declare\\b|begin\\b|<<)|^create\\s+(?:or\\s+replace\\s+)?(?:editionable\\s+|noneditionable\\s+)?"
                    + "(?:procedure|function|package|trigger)\\b", CI);
    private static final Pattern CREATE_UNIT = Pattern.compile(
            "^create\\s+(?:or\\s+replace\\s+)?(?:editionable\\s+|noneditionable\\s+)?"
                    + "(procedure|function|package\\s+body|package|trigger)\\s+([\\w$#.\"]+)", CI);

    private static final Pattern FORBIDDEN = Pattern.compile(
            "\\b(?:grant|revoke|alter|rename|audit|noaudit|shutdown|startup|flashback)\\b"
                    + "|\\bdbms_(?!output\\b|random\\b)\\w*|\\butl_\\w*|\\bowa_\\w*|\\bsys\\.|\\bdba_\\w*|\\bv\\$\\w*|\\bgv\\$\\w*"
                    + "|\\bcreate (?:public |or replace )?(?:user|role|profile|database|directory|synonym|library|java|context|"
                    + "materialized|type|edition|cluster|dimension)\\b"
                    + "|\\bdrop (?:public )?(?:user|role|profile|database|directory|synonym|library|java|context|"
                    + "materialized|type|edition|cluster|dimension)\\b"
                    + "|database link|\\bexecute as\\b|\\bpurge (?:recyclebin|dba_recyclebin)\\b", CI);

    private static final String NAME = "([\\w$#.\"]+)";
    private static final Pattern P_INSERT = Pattern.compile("\\binsert (?:all )?into " + NAME);
    private static final Pattern P_UPDATE = Pattern.compile("(?<!\\bfor )\\bupdate (?!of\\b|on\\b|or\\b|set\\b|\\()" + NAME);
    private static final Pattern P_DELETE = Pattern.compile("\\bdelete (?:from )?(?!on\\b|or\\b|from\\b)" + NAME);
    private static final Pattern P_MERGE = Pattern.compile("\\bmerge into " + NAME);
    private static final Pattern P_TRUNC = Pattern.compile("\\btruncate (?:table )?" + NAME);
    private static final Pattern P_DROP = Pattern.compile("\\bdrop (package body|\\w+) (?:if exists )?" + NAME);
    private static final Pattern P_CREATE = Pattern.compile(
            "\\bcreate (?:or replace )?(?:force )?(?:editionable |noneditionable )?(?:global temporary )?(?:unique )?"
                    + "(table|view|sequence|procedure|function|package body|package|trigger|index) " + NAME);
    private static final Pattern P_INDEX_ON = Pattern.compile("\\bcreate (?:unique )?index [\\w$#.\"]+ on " + NAME);
    private static final Pattern P_TRIGGER_ON = Pattern.compile(
            "\\bcreate (?:or replace )?trigger [\\w$#.\"]+ (?:before|after|instead of) [\\w ,]*?\\bon " + NAME);
    private static final Pattern P_CALL = Pattern.compile("^call " + NAME);
    private static final Pattern P_EXEC_IMM = Pattern.compile("\\bexecute immediate\\b");
    private static final Pattern P_EXEC_IMM_OK = Pattern.compile(
            "\\bexecute immediate '(?:[^']|'')*'(?= ?(?:;|into\\b|using\\b|returning\\b|bulk\\b))");
    private static final Pattern P_OPEN_FOR_BAD = Pattern.compile("\\bopen [\\w$#.]+ for (?!select\\b|with\\b|')");

    private static final java.util.Set<String> DROP_KINDS = java.util.Set.of(
            "table", "view", "sequence", "procedure", "function", "package", "package body", "trigger", "index");

    private PlsqlGuard() {
    }

    /** 스크립트를 실행 단위로 나누고 각 단위를 검증한다. 문제가 있으면 IllegalArgumentException. */
    public static List<Unit> parse(String script) {
        if (script == null || script.isBlank()) throw new IllegalArgumentException("실행할 내용을 입력하세요.");
        if (script.length() > MAX_LEN) throw new IllegalArgumentException("스크립트가 너무 깁니다 (최대 " + MAX_LEN + "자).");
        String text = stripComments(script.replace("\r\n", "\n").replace('\r', '\n'));
        List<Unit> units = new ArrayList<>();
        for (String chunk : SLASH_LINE.split(text)) {
            String c = chunk.strip();
            if (c.isEmpty()) continue;
            if (UNIT_START.matcher(c).find()) {
                units.add(plsqlUnit(c));
            } else {
                for (String stmt : splitSemicolons(c)) {
                    units.add(plainUnit(stmt));
                }
            }
        }
        if (units.isEmpty()) throw new IllegalArgumentException("실행할 문장이 없습니다.");
        if (units.size() > MAX_UNITS) throw new IllegalArgumentException("한 번에 최대 " + MAX_UNITS + "개 문장까지 실행할 수 있습니다.");
        for (int i = 0; i < units.size(); i++) {
            try {
                check(units.get(i).sql());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException((i + 1) + "번째 문장: " + e.getMessage());
            }
        }
        return units;
    }

    private static Unit plsqlUnit(String c) {
        String sql = c.endsWith(";") ? c : c + ";";
        Matcher m = CREATE_UNIT.matcher(c);
        if (m.find()) {
            return new Unit(sql, Kind.CREATE_UNIT, m.group(1).toUpperCase(Locale.ROOT).replaceAll("\\s+", " "),
                    m.group(2).toUpperCase(Locale.ROOT));
        }
        return new Unit(sql, Kind.BLOCK, null, null);
    }

    private static Unit plainUnit(String stmt) {
        String s = stmt.strip();
        String first = s.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        Kind k = switch (first) {
            case "select", "with" -> Kind.QUERY;
            case "insert", "update", "delete", "merge" -> Kind.DML;
            case "create", "drop", "truncate" -> Kind.DDL;
            case "commit", "rollback", "savepoint" -> Kind.TCL;
            case "call" -> Kind.CALL;
            default -> throw new IllegalArgumentException("허용되지 않는 문장입니다: " + first.toUpperCase(Locale.ROOT));
        };
        return new Unit(s, k, null, null);
    }

    /** 한 단위에 대한 규칙 검사 */
    static void check(String sql) {
        String raw = sql.toLowerCase(Locale.ROOT);
        if (Pattern.compile("\\b(?:n?q)'").matcher(raw).find()) {
            throw new IllegalArgumentException("q'[...]' 형식의 문자열은 지원하지 않습니다. 작은따옴표 문자열을 쓰세요.");
        }
        String low = raw.replaceAll("\\s+", " ");
        Matcher f = FORBIDDEN.matcher(low);
        if (f.find()) {
            throw new IllegalArgumentException("실습장에서 사용할 수 없는 구문입니다: " + f.group().trim());
        }
        int imm = count(P_EXEC_IMM, low);
        if (imm != count(P_EXEC_IMM_OK, low)) {
            throw new IllegalArgumentException("EXECUTE IMMEDIATE 는 작은따옴표 문자열 리터럴만 쓸 수 있습니다 (문자열 연결 || 이나 변수로 만든 SQL 은 차단됩니다).");
        }
        if (P_OPEN_FOR_BAD.matcher(low).find()) {
            throw new IllegalArgumentException("OPEN ... FOR 는 SELECT 문 또는 문자열 리터럴만 쓸 수 있습니다.");
        }
        for (Pattern p : List.of(P_INSERT, P_UPDATE, P_DELETE, P_MERGE, P_TRUNC, P_INDEX_ON, P_TRIGGER_ON)) {
            Matcher m = p.matcher(low);
            while (m.find()) requirePlab(m.group(1), "변경");
        }
        Matcher c = P_CALL.matcher(low);
        if (c.find()) requirePlab(c.group(1), "호출");

        int drops = 0;
        Matcher d = P_DROP.matcher(low);
        while (d.find()) {
            drops++;
            if (!DROP_KINDS.contains(d.group(1))) throw new IllegalArgumentException("삭제할 수 없는 객체 종류입니다: " + d.group(1).toUpperCase(Locale.ROOT));
            requirePlab(d.group(2), "삭제");
        }
        if (drops != count(Pattern.compile("\\bdrop\\b"), low)) {
            throw new IllegalArgumentException("DROP 문을 해석할 수 없습니다. DROP TABLE|VIEW|SEQUENCE|PROCEDURE|FUNCTION|PACKAGE|TRIGGER PLAB_이름 형식만 쓸 수 있습니다.");
        }
        int creates = 0;
        Matcher cr = P_CREATE.matcher(low);
        while (cr.find()) {
            creates++;
            requirePlab(cr.group(2), "생성");
        }
        if (creates != count(Pattern.compile("\\bcreate\\b"), low)) {
            throw new IllegalArgumentException("CREATE 문을 해석할 수 없습니다. TABLE|VIEW|SEQUENCE|INDEX|PROCEDURE|FUNCTION|PACKAGE|TRIGGER 만 만들 수 있습니다.");
        }
    }

    private static void requirePlab(String name, String what) {
        if (!name.matches("plab_[a-z0-9_$#]*")) {
            throw new IllegalArgumentException(what + " 대상 '" + name.toUpperCase(Locale.ROOT)
                    + "' 은(는) 허용되지 않습니다. 변경/생성/삭제는 이름이 PLAB_ 로 시작하는 객체에만 할 수 있습니다 (EMP, DEPT 는 읽기만 가능).");
        }
    }

    private static int count(Pattern p, String s) {
        Matcher m = p.matcher(s);
        int n = 0;
        while (m.find()) n++;
        return n;
    }

    /** -- 주석과 /* *&#47; 주석을 지운다. 문자열 리터럴 안과 힌트(/*+ ... *&#47;)는 그대로 둔다. */
    static String stripComments(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int i = 0, n = s.length();
        while (i < n) {
            char ch = s.charAt(i);
            if (ch == '\'') {
                int j = i + 1;
                while (j < n) {
                    if (s.charAt(j) == '\'') {
                        if (j + 1 < n && s.charAt(j + 1) == '\'') {
                            j += 2;
                            continue;
                        }
                        break;
                    }
                    j++;
                }
                out.append(s, i, Math.min(j + 1, n));
                i = j + 1;
            } else if (ch == '-' && i + 1 < n && s.charAt(i + 1) == '-') {
                while (i < n && s.charAt(i) != '\n') i++;
            } else if (ch == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int end = s.indexOf("*/", i + 2);
                int stop = end < 0 ? n : end + 2;
                if (i + 2 < n && s.charAt(i + 2) == '+') out.append(s, i, stop);
                else out.append(' ');
                i = stop;
            } else {
                out.append(ch);
                i++;
            }
        }
        return out.toString();
    }

    /** 문자열 리터럴 밖의 세미콜론으로 나눈다. */
    static List<String> splitSemicolons(String s) {
        List<String> parts = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inStr = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\'') {
                if (inStr && i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                    cur.append("''");
                    i++;
                    continue;
                }
                inStr = !inStr;
            }
            if (ch == ';' && !inStr) {
                if (!cur.toString().isBlank()) parts.add(cur.toString().strip());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        if (!cur.toString().isBlank()) parts.add(cur.toString().strip());
        return parts;
    }
}
