package com.example.oraclelab;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 튜닝 가이드 (규칙 기반, 참고용).
 *  1) SQL 문장 점검      : SELECT *, 컬럼 가공, LIKE '%..', 부정 조건, ROWNUM+ORDER BY 등
 *  2) 인덱스 제안        : WHERE/JOIN 조건 컬럼을 찾아 DB 메타데이터의 기존 인덱스와 비교
 *  3) 실행계획 기반 점검 : Full Scan + 필터 조건, 암묵적 형변환 의심, 예상/실제 행 수 차이 (Oracle DBMS_XPLAN 형식)
 * SQL 은 실행하지 않고 텍스트와 메타데이터만 읽는다.
 */
@Component
public class QueryAdvisor {

    public record Advice(String level, String title, String detail, String sql) {
    }

    private static final Set<String> FROM_STOPS = Set.of("WHERE", "GROUP", "ORDER", "HAVING", "UNION", "INTERSECT",
            "MINUS", "FETCH", "OFFSET", "CONNECT", "START", "FOR");
    private static final Set<String> WHERE_STOPS = Set.of("GROUP", "ORDER", "HAVING", "UNION", "INTERSECT",
            "MINUS", "FETCH", "OFFSET", "CONNECT", "START", "FOR");
    private static final Set<String> ON_STOPS = Set.of("JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS", "NATURAL",
            "WHERE", "GROUP", "ORDER", "HAVING", "UNION", "INTERSECT", "MINUS", "FETCH", "OFFSET", "CONNECT", "START", "FOR");
    private static final Set<String> NOT_COLUMNS = Set.of("NULL", "SYSDATE", "SYSTIMESTAMP", "CURRENT_DATE",
            "CURRENT_TIMESTAMP", "ROWNUM", "LEVEL", "DATE", "TIMESTAMP", "INTERVAL", "DUAL", "TRUE", "FALSE",
            "YEAR", "MONTH", "DAY", "HOUR", "MINUTE", "SECOND", "DISTINCT", "ALL", "SELECT");
    private static final Set<String> RESERVED = Set.of("ON", "WHERE", "JOIN", "LEFT", "RIGHT", "INNER", "FULL", "CROSS",
            "NATURAL", "OUTER", "GROUP", "ORDER", "HAVING", "UNION", "SELECT", "FROM", "AND", "OR", "SET", "USING");

    private static final Pattern TABLE_REF = Pattern.compile(
            "^(?:[A-Z_]\\w*\\.)?([A-Z_][A-Z0-9_$#]*)(?:\\s+(?:AS\\s+)?([A-Z_][A-Z0-9_$#]*))?$");
    private static final Pattern COND = Pattern.compile(
            "^(?:([A-Z_]\\w*)\\.)?([A-Z_][A-Z0-9_$#]*)\\s*(<>|!=|<=|>=|=|<|>|LIKE\\b|BETWEEN\\b|IN\\b|IS\\b)\\s*(.*)$");
    private static final Pattern IDENT_REF = Pattern.compile("^(?:([A-Z_]\\w*)\\.)?([A-Z_][A-Z0-9_$#]*)$");
    private static final Pattern FUNC_ON_COL = Pattern.compile(
            "\\b(TO_CHAR|TO_DATE|TO_NUMBER|TRUNC|ROUND|SUBSTR|INSTR|UPPER|LOWER|INITCAP|NVL|NVL2|DECODE|LENGTH|TRIM|LTRIM|RTRIM|"
                    + "REPLACE|TRANSLATE|CAST|COALESCE|CONCAT|ABS|MOD|FLOOR|CEIL|ADD_MONTHS|LAST_DAY|EXTRACT)\\s*\\(\\s*"
                    + "(?:[A-Z_]\\w*\\.)?([A-Z_][A-Z0-9_$#]*)\\s*[,)\\s]");
    private static final Pattern ARITH_ON_COL = Pattern.compile(
            "(?<![\\w.])(?:[A-Z_]\\w*\\.)?([A-Z_][A-Z0-9_$#]*)\\s*[-+*/]\\s*[\\w.]+\\s*(?:<>|!=|<=|>=|=|<|>)");
    private static final Pattern NUMBER = Pattern.compile("^-?\\d+(\\.\\d+)?$");

    private final JdbcTemplate jdbc;

    public QueryAdvisor(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** SQL 을 실행하지 않고 가이드만 만든다. */
    public List<Advice> adviseOnly(String rawSql) {
        String sql = SqlGuard.validate(rawSql);
        return jdbc.execute((ConnectionCallback<List<Advice>>) con -> analyze(con, sql, List.of(), false));
    }

    public List<Advice> analyze(Connection con, String sql, List<String> planLines, boolean actual) {
        List<Advice> out = new ArrayList<>();
        try {
            boolean oracle = con.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("oracle");
            Prepared p = prepare(sql);
            lint(p, out);
            indexAdvice(con, p, oracle, out);
            planAdvice(con, planLines, actual, oracle, out);
        } catch (Exception e) {
            out.add(new Advice("info", "가이드 분석 중 일부를 건너뛰었습니다",
                    String.valueOf(e.getMessage()).lines().findFirst().orElse(""), null));
        }
        if (out.stream().noneMatch(a -> a.level().equals("bad") || a.level().equals("warn"))) {
            out.add(new Advice("ok", "눈에 띄는 문제는 발견되지 않았습니다",
                    "규칙 기반 점검이라 완벽하지 않습니다. 실제 실행계획의 Buffers(읽은 블록 수)와 A-Rows 를 함께 확인하세요.", null));
        }
        List<String> order = List.of("bad", "warn", "info", "ok");
        out.sort(Comparator.comparingInt(a -> order.indexOf(a.level())));
        return dedupe(out);
    }

    // ------------------------------------------------------------------ 1) 문장 점검

    private record Prepared(String masked, String withLits) {
    }

    private static Prepared prepare(String sql) {
        String noComment = sql.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("--[^\\n]*", " ");
        String masked = noComment.replaceAll("'(?:[^']|'')*'", "'#'").replaceAll("\\s+", " ").trim().toUpperCase(Locale.ROOT);
        return new Prepared(masked, noComment.replaceAll("\\s+", " ").trim());
    }

    private void lint(Prepared p, List<Advice> out) {
        String m = p.masked();
        if (Pattern.compile("\\bSELECT\\s+(?:DISTINCT\\s+)?\\*|,\\s*\\*\\s*(?:FROM|,)|\\b\\w+\\.\\*").matcher(m).find()) {
            out.add(new Advice("warn", "SELECT * 사용",
                    "필요하지 않은 컬럼까지 읽어 오면 테이블 접근이 늘고, 필요한 컬럼이 모두 인덱스에 있어도 커버링 인덱스를 쓸 수 없습니다. 필요한 컬럼만 나열하세요.", null));
        }

        List<String> conds = new ArrayList<>(clausesAfter(m, "WHERE", WHERE_STOPS));
        conds.addAll(clausesAfter(m, "ON", ON_STOPS));
        Set<String> seen = new HashSet<>();
        for (String c : conds) {
            Matcher f = FUNC_ON_COL.matcher(c);
            while (f.find()) {
                String fn = f.group(1), col = f.group(2);
                if (NOT_COLUMNS.contains(col) || !seen.add(fn + col)) continue;
                out.add(new Advice("warn", "조건절에서 컬럼 " + col + " 을 " + fn + "() 로 가공",
                        "컬럼을 함수로 감싸면 그 컬럼의 인덱스를 범위 탐색(RANGE SCAN)에 쓸 수 없습니다. 컬럼은 그대로 두고 비교 상수 쪽을 변환하세요 "
                                + "(예: 날짜는 col >= 시작 AND col < 다음날). 꼭 필요하면 함수기반 인덱스를 고려합니다.", null));
            }
            Matcher a = ARITH_ON_COL.matcher(c);
            while (a.find()) {
                String col = a.group(1);
                if (NOT_COLUMNS.contains(col) || !seen.add("ARITH" + col)) continue;
                out.add(new Advice("warn", "조건절에서 컬럼 " + col + " 에 산술 연산",
                        "col * 12 > 1000 처럼 컬럼 쪽에서 계산하면 인덱스를 못 탑니다. 상수 쪽으로 옮기세요 (col > 1000 / 12).", null));
            }
        }
        for (String c : clausesAfter(p.withLits(), "WHERE", WHERE_STOPS)) {
            if (Pattern.compile("(?i)LIKE\\s+'[%_]").matcher(c).find()) {
                out.add(new Advice("warn", "LIKE 앞쪽 와일드카드 ('%...')",
                        "앞부분을 모르면 인덱스 정렬 순서를 활용할 수 없어 전체를 훑습니다. 'ABC%' 처럼 앞부분을 고정하거나, 뒷부분 검색은 REVERSE 함수기반 인덱스/Oracle Text 를 검토하세요.", null));
                break;
            }
        }
        for (String c : clausesAfter(m, "WHERE", WHERE_STOPS)) {
            if (Pattern.compile("<>|!=|\\bNOT\\s+IN\\b|\\bNOT\\s+LIKE\\b").matcher(c).find()) {
                out.add(new Advice("info", "부정 조건 (<>, !=, NOT IN, NOT LIKE)",
                        "'~가 아닌 것'은 대부분의 행이 해당돼서 인덱스가 거의 쓰이지 않습니다. 가능하면 긍정 조건(IN, =)으로 바꾸고, NOT IN 은 NULL 이 섞이면 결과가 비는 문제도 있어 NOT EXISTS 를 고려하세요.", null));
                break;
            }
        }
        for (String c : conds) {
            if (splitTop(c).hasOr) {
                out.add(new Advice("info", "OR 조건",
                        "서로 다른 컬럼을 OR 로 묶으면 인덱스를 못 쓰기 쉽습니다. 같은 컬럼이면 IN 으로, 다른 컬럼이면 UNION ALL 로 나눠 각각 인덱스를 타게 하는 방법을 검토하세요. (이 경우 인덱스 제안은 생략합니다)", null));
                break;
            }
        }

        String noWindow = m.replaceAll("OVER\\s*\\([^()]*\\)", " ");
        boolean hasLimit = Pattern.compile("\\bROWNUM\\b|\\bFETCH\\b").matcher(m).find();
        long selects = Pattern.compile("\\bSELECT\\b").matcher(m).results().count();
        if (hasLimit && selects == 1 && Pattern.compile("\\bROWNUM\\b").matcher(m).find()
                && Pattern.compile("\\bORDER BY\\b").matcher(noWindow).find()) {
            out.add(new Advice("bad", "ROWNUM 과 ORDER BY 를 같은 SELECT 에서 사용",
                    "ROWNUM 은 정렬보다 먼저 적용되어 '정렬된 상위 n건'이 되지 않습니다. 정렬을 서브쿼리(인라인 뷰)로 감싼 뒤 바깥에서 ROWNUM 을 적용하거나 FETCH FIRST n ROWS ONLY(12c+) 를 쓰세요.",
                    "SELECT * FROM (SELECT ... ORDER BY ...) WHERE ROWNUM <= n"));
        } else if (!hasLimit && Pattern.compile("\\bORDER BY\\b").matcher(noWindow).find()
                && Pattern.compile("\\bFROM\\s+(?!DUAL\\b)").matcher(m).find()) {
            out.add(new Advice("info", "ORDER BY 에 건수 제한 없음",
                    "대량이면 정렬 비용이 큽니다. 상위 몇 건만 필요하면 Top-N(FETCH FIRST / ROWNUM)으로 제한하고, 정렬 컬럼에 인덱스가 있으면 정렬 자체를 생략할 수 있습니다(정렬 컬럼은 NOT NULL 이어야 함).", null));
        }
        Matcher hv = Pattern.compile("\\bHAVING\\b(.*?)(?:\\bORDER\\b|$)").matcher(m);
        if (hv.find() && !Pattern.compile("\\b(COUNT|SUM|AVG|MIN|MAX|STDDEV|VARIANCE|LISTAGG)\\s*\\(").matcher(hv.group(1)).find()) {
            out.add(new Advice("warn", "HAVING 에 집계 함수가 없는 조건",
                    "그룹으로 묶기 전에 걸러낼 수 있는 조건은 WHERE 로 옮기세요. 그룹화할 행 수가 줄어 훨씬 빠릅니다.", null));
        }
        if (!Pattern.compile("\\bWHERE\\b").matcher(m).find() && !hasLimit
                && Pattern.compile("\\bFROM\\s+(?!DUAL\\b)").matcher(m).find()
                && !Pattern.compile("^SELECT\\s+(COUNT|SUM|AVG|MIN|MAX)\\s*\\(").matcher(m).find()) {
            out.add(new Advice("info", "WHERE 조건이 없습니다",
                    "테이블 전체를 읽습니다. 필요한 행만 조건으로 거르거나 Top-N 으로 제한할 수 있는지 확인하세요.", null));
        }
        if (Pattern.compile("\\bSELECT\\s+DISTINCT\\b").matcher(m).find()) {
            out.add(new Advice("info", "DISTINCT 사용",
                    "중복 제거를 위해 정렬/해시 작업이 필요합니다. 조인 때문에 생긴 중복이라면 조인 대신 EXISTS 를 쓰는 것이 더 나을 수 있습니다.", null));
        }
        if (Pattern.compile("\\bIN\\s*\\(\\s*SELECT\\b").matcher(m).find()) {
            out.add(new Advice("info", "IN (서브쿼리)",
                    "서브쿼리 결과가 크면 EXISTS 또는 조인이 더 유리할 수 있습니다. 실행계획에서 SEMI JOIN 으로 풀렸는지 확인하세요.", null));
        }
    }

    // ------------------------------------------------------------------ 2) 인덱스 제안

    private static final class Use {
        final LinkedHashSet<String> eq = new LinkedHashSet<>();
        final LinkedHashSet<String> join = new LinkedHashSet<>();
        final LinkedHashSet<String> range = new LinkedHashSet<>();
    }

    private void indexAdvice(Connection con, Prepared p, boolean oracle, List<Advice> out) throws SQLException {
        String schema = con.getSchema();
        Map<String, String> alias = new LinkedHashMap<>();
        Set<String> tables = new LinkedHashSet<>();
        Map<String, Boolean> exists = new HashMap<>();

        for (String from : clausesAfter(p.masked(), "FROM", FROM_STOPS)) {
            for (String piece : from.split("\\b(?:(?:INNER|LEFT|RIGHT|FULL|CROSS|NATURAL)\\s+)?(?:OUTER\\s+)?JOIN\\b|,")) {
                String t = piece;
                Matcher on = Pattern.compile("\\bON\\b").matcher(t);
                if (on.find()) t = t.substring(0, on.start());
                Matcher m = TABLE_REF.matcher(t.trim());
                if (!m.matches()) continue;
                String tab = m.group(1), al = m.group(2);
                if (al != null && RESERVED.contains(al)) al = null;
                if (NOT_COLUMNS.contains(tab) || RESERVED.contains(tab)) continue;
                if (!exists.computeIfAbsent(tab, k -> tableExists(con, schema, k))) continue;
                tables.add(tab);
                alias.put(tab, tab);
                if (al != null) alias.put(al, tab);
            }
        }
        if (tables.isEmpty()) return;

        Map<String, Map<String, Integer>> colCache = new HashMap<>();
        Map<String, Use> uses = new LinkedHashMap<>();
        for (String t : tables) uses.put(t, new Use());
        Set<String> warned = new HashSet<>();

        List<String> clauses = new ArrayList<>(clausesAfter(p.masked(), "WHERE", WHERE_STOPS));
        clauses.addAll(clausesAfter(p.masked(), "ON", ON_STOPS));
        for (String clause : clauses) {
            Split sp = splitTop(clause);
            if (sp.hasOr) continue;
            for (String raw : sp.parts) {
                Matcher c = COND.matcher(stripParens(raw.trim()));
                if (!c.matches()) continue;
                String op = c.group(3).trim(), right = c.group(4).trim();
                String lt = resolve(con, schema, c.group(1), c.group(2), alias, tables, colCache);
                if (lt == null) continue;
                String lcol = c.group(2);
                if (op.equals("<>") || op.equals("!=") || op.equals("IS")) continue;

                Integer type = cols(con, schema, lt, colCache).get(lcol);
                if (NUMBER.matcher(right).matches() && isChar(type) && warned.add("N" + lt + lcol)) {
                    // 문자 컬럼을 숫자와 비교 -> 컬럼 쪽이 TO_NUMBER 로 변환됨
                    out.add(new Advice("bad", "암묵적 형변환: " + lt + "." + lcol + " (문자) = 숫자",
                            "문자 컬럼을 숫자와 비교하면 Oracle 이 컬럼 쪽을 TO_NUMBER(" + lcol + ") 로 바꿔서 인덱스를 못 탑니다. 비교 상수를 문자('...')로 맞추세요.", null));
                    continue;
                }
                if (right.startsWith("'") && isDate(type) && warned.add("D" + lt + lcol)) {
                    out.add(new Advice("info", "문자로 날짜 비교: " + lt + "." + lcol,
                            "날짜 컬럼을 문자 상수와 비교하면 세션의 NLS 날짜 형식에 의존합니다. DATE '2025-03-15' 또는 TO_DATE(..., 'YYYY-MM-DD') 를 사용하세요.", null));
                }
                if (op.startsWith("LIKE")) {
                    if (Pattern.compile("(?i)\\b" + lcol + "\\s+LIKE\\s+'[%_]").matcher(p.withLits()).find()) continue;
                    uses.get(lt).range.add(lcol);
                    continue;
                }
                Matcher id = IDENT_REF.matcher(right);
                if (op.equals("=") && id.matches() && !NOT_COLUMNS.contains(id.group(2)) && !right.startsWith(":")) {
                    String rt = resolve(con, schema, id.group(1), id.group(2), alias, tables, colCache);
                    if (rt != null) {
                        uses.get(lt).join.add(lcol);
                        uses.get(rt).join.add(id.group(2));
                        continue;
                    }
                }
                if (right.startsWith("(SELECT")) continue;
                if (op.equals("=") || op.startsWith("IN")) uses.get(lt).eq.add(lcol);
                else uses.get(lt).range.add(lcol);
            }
        }

        for (String tab : tables) {
            Map<String, List<String>> idx = indexes(con, schema, tab);
            Long rows = estimateRows(con, tab, oracle);
            String idxText = idx.isEmpty() ? "인덱스 없음"
                    : String.join(", ", idx.entrySet().stream().map(e -> e.getKey() + "(" + String.join(", ", e.getValue()) + ")").toList());
            out.add(new Advice("info", tab + " 의 현재 인덱스" + (rows != null ? " · 약 " + String.format("%,d", rows) + "행" : ""), idxText, null));

            Use u = uses.get(tab);
            LinkedHashSet<String> needed = new LinkedHashSet<>(u.eq);
            needed.addAll(u.join);
            List<String> chosen = new ArrayList<>(needed);
            if (!u.range.isEmpty() && chosen.size() < 3) chosen.add(u.range.iterator().next());
            if (chosen.isEmpty()) continue;
            if (chosen.size() > 3) chosen = chosen.subList(0, 3);

            if (rows != null && rows < 1000) {
                out.add(new Advice("info", tab + ": 소량 테이블(" + rows + "행)",
                        "행이 적으면 Full Scan 이 인덱스보다 빠르거나 비슷합니다. 인덱스를 만들 필요가 없습니다.", null));
                continue;
            }
            Set<String> must = needed.isEmpty() ? new LinkedHashSet<>(List.of(chosen.get(0))) : needed;
            String cover = null;
            for (var e : idx.entrySet()) {
                List<String> ic = e.getValue();
                if (ic.size() >= must.size() && new HashSet<>(ic.subList(0, must.size())).equals(must)) {
                    cover = e.getKey();
                    break;
                }
            }
            String cols = String.join(", ", chosen);
            if (cover != null) {
                out.add(new Advice("ok", "사용 가능한 인덱스 있음: " + tab + " (" + cols + ")",
                        cover + " 인덱스가 조건 컬럼을 커버합니다. 그래도 실행계획이 Full Scan 이면 컬럼 가공/형변환, 조회 비율이 너무 큼(전체의 5~10% 이상), 통계가 오래됨을 의심하세요.", null));
                continue;
            }
            StringBuilder why = new StringBuilder("조건에 쓰인 컬럼입니다 —");
            if (!u.eq.isEmpty()) why.append(" 등치(=/IN): ").append(u.eq);
            if (!u.join.isEmpty()) why.append(" 조인: ").append(u.join);
            if (!u.range.isEmpty()) why.append(" 범위/LIKE: ").append(u.range);
            why.append(". 복합 인덱스는 등치·조인 컬럼을 앞에, 범위 컬럼을 뒤에 둡니다. ")
                    .append("조회하는 컬럼까지 인덱스에 넣으면(커버링) 테이블 접근도 줄지만 인덱스가 커집니다. ")
                    .append("인덱스는 INSERT/UPDATE 비용을 늘리므로 조건의 선택도(걸러지는 비율)와 쓰기 빈도를 함께 고려하세요.");
            if (chosen.size() == 1 && oracle) {
                Long nd = distinct(con, tab, chosen.get(0));
                if (nd != null && nd <= 10 && rows != null && rows >= 10000) {
                    why.append(" ⚠ 이 컬럼은 값 종류가 ").append(nd).append("개뿐이라 단독 인덱스의 효과가 낮을 수 있습니다.");
                }
            }
            String name = ("IX_" + tab + "_" + String.join("_", chosen));
            if (name.length() > 30) name = name.substring(0, 30);
            out.add(new Advice("warn", "인덱스 제안: " + tab + " (" + cols + ")", why.toString(),
                    "CREATE INDEX " + name + " ON " + tab + " (" + cols + ")"));
        }
    }

    // ------------------------------------------------------------------ 3) 실행계획 기반

    private void planAdvice(Connection con, List<String> lines, boolean actual, boolean oracle, List<Advice> out) {
        if (lines == null || lines.isEmpty()) return;
        int hdr = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains("| Operation")) {
                hdr = i;
                break;
            }
        }
        if (hdr < 0) return;
        List<String> h = splitCols(lines.get(hdr));
        int iId = h.indexOf("Id"), iOp = h.indexOf("Operation"), iName = h.indexOf("Name");
        int iStarts = h.indexOf("Starts"), iE = h.indexOf("E-Rows"), iA = h.indexOf("A-Rows");
        if (iId < 0 || iOp < 0) return;

        Map<String, String> preds = new LinkedHashMap<>();
        Pattern ps = Pattern.compile("^\\s*(\\d+)\\s*-\\s*(access|filter)\\((.*)$");
        String cur = null;
        boolean inPred = false;
        for (String l : lines) {
            if (l.startsWith("Predicate Information")) {
                inPred = true;
                continue;
            }
            if (!inPred) continue;
            Matcher m = ps.matcher(l);
            if (m.find()) {
                cur = m.group(1);
                preds.merge(cur, m.group(2) + "(" + m.group(3), (a, b) -> a + " / " + b);
            } else if (cur != null && l.startsWith(" ") && !l.isBlank()) {
                preds.merge(cur, " " + l.strip(), String::concat);
            } else if (l.isBlank() || l.startsWith("Note") || l.startsWith("-")) {
                cur = null;
            }
        }

        List<Advice> mismatches = new ArrayList<>();
        int dash = 0;
        for (int j = hdr + 1; j < lines.size(); j++) {
            String line = lines.get(j);
            if (line.startsWith("-")) {
                if (++dash >= 2) break;
                continue;
            }
            if (!line.startsWith("|")) continue;
            List<String> c = splitCols(line);
            if (c.size() <= iOp) continue;
            String id = c.get(iId).replace("*", "").trim(), op = c.get(iOp), name = iName >= 0 && c.size() > iName ? c.get(iName) : "";
            String pr = preds.get(id);

            if (op.contains("TABLE ACCESS") && op.contains("FULL") && !name.isBlank()) {
                Long rows = estimateRows(con, name, oracle);
                if (rows != null && rows < 1000) continue;
                boolean conv = pr != null && (pr.contains("TO_NUMBER(\"") || pr.contains("INTERNAL_FUNCTION(\""));
                if (conv) {
                    out.add(new Advice("bad", "실행계획 Id " + id + ": " + name + " Full Scan — 암묵적 형변환 의심",
                            "필터에 " + (pr.contains("TO_NUMBER") ? "TO_NUMBER" : "INTERNAL_FUNCTION") + "(컬럼) 이 보입니다. 컬럼 타입과 비교값 타입이 달라 컬럼이 변환되고 있습니다. 필터: " + pr, null));
                } else if (pr != null) {
                    out.add(new Advice("warn", "실행계획 Id " + id + ": " + name + " 를 Full Scan",
                            "조건 " + pr + " 의 컬럼에 쓸 수 있는 인덱스가 없거나 옵티마이저가 쓰지 않았습니다. 이 조건으로 걸러지는 행이 전체의 소수(대략 5~10% 이하)라면 인덱스를 검토하세요.", null));
                } else {
                    out.add(new Advice("info", "실행계획 Id " + id + ": " + name + " 전체를 읽음",
                            "걸러내는 조건 없이 테이블 전체를 읽습니다. 의도한 것인지 확인하세요.", null));
                }
            }
            if (actual && iE >= 0 && iA >= 0 && c.size() > Math.max(iE, iA)) {
                Double e = parseCount(c.get(iE)), a = parseCount(c.get(iA));
                double starts = iStarts >= 0 && c.size() > iStarts && parseCount(c.get(iStarts)) != null ? parseCount(c.get(iStarts)) : 1;
                if (e != null && a != null) {
                    double exp = e * Math.max(starts, 1);
                    double big = Math.max(exp, a), small = Math.max(Math.min(exp, a), 1);
                    if (big >= 100 && big / small >= 10) {
                        mismatches.add(new Advice("warn", "예상/실제 행 수 차이 (Id " + id + (name.isBlank() ? "" : ", " + name) + ")",
                                "예상 " + fmt(exp) + "행 vs 실제 " + fmt(a) + "행. 통계가 오래됐거나 데이터 분포가 치우쳐 있으면 옵티마이저가 잘못된 접근 방식을 고릅니다. 통계를 다시 수집해 보세요.",
                                name.isBlank() ? null : "EXEC DBMS_STATS.GATHER_TABLE_STATS(USER, '" + name + "')"));
                    }
                }
            }
        }
        out.addAll(mismatches.subList(0, Math.min(2, mismatches.size())));
    }

    // ------------------------------------------------------------------ 파싱 도우미

    private record Split(List<String> parts, boolean hasOr) {
    }

    private static boolean isWord(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_' || ch == '$' || ch == '#';
    }

    private static boolean wordAt(String s, int i, String w) {
        return s.startsWith(w, i) && (i == 0 || !isWord(s.charAt(i - 1)))
                && (i + w.length() >= s.length() || !isWord(s.charAt(i + w.length())));
    }

    private static int endOfClause(String s, int from, Set<String> stops) {
        int depth = 0;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                if (depth == 0) return i;
                depth--;
            } else if (depth == 0 && Character.isLetter(c) && (i == from || !isWord(s.charAt(i - 1)))) {
                for (String st : stops) if (wordAt(s, i, st)) return i;
            }
        }
        return s.length();
    }

    private static List<String> clausesAfter(String s, String kw, Set<String> stops) {
        List<String> res = new ArrayList<>();
        Matcher m = Pattern.compile("\\b" + kw + "\\b").matcher(s);
        while (m.find()) {
            int end = endOfClause(s, m.end(), stops);
            res.add(s.substring(m.end(), end).trim());
        }
        return res;
    }

    private static Split splitTop(String clause) {
        List<String> parts = new ArrayList<>();
        boolean hasOr = false, between = false;
        int depth = 0, start = 0;
        for (int i = 0; i < clause.length(); i++) {
            char c = clause.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (depth == 0 && Character.isLetter(c) && (i == 0 || !isWord(clause.charAt(i - 1)))) {
                if (wordAt(clause, i, "BETWEEN")) between = true;
                else if (wordAt(clause, i, "AND")) {
                    if (between) between = false;
                    else {
                        parts.add(clause.substring(start, i));
                        start = i + 3;
                    }
                } else if (wordAt(clause, i, "OR")) {
                    hasOr = true;
                    parts.add(clause.substring(start, i));
                    start = i + 2;
                }
            }
        }
        parts.add(clause.substring(start));
        return new Split(parts, hasOr);
    }

    private static String stripParens(String s) {
        String t = s.trim();
        while (t.startsWith("(") && t.endsWith(")")) {
            int depth = 0;
            boolean wraps = true;
            for (int i = 0; i < t.length(); i++) {
                if (t.charAt(i) == '(') depth++;
                else if (t.charAt(i) == ')') {
                    depth--;
                    if (depth == 0 && i < t.length() - 1) {
                        wraps = false;
                        break;
                    }
                }
            }
            if (!wraps) break;
            t = t.substring(1, t.length() - 1).trim();
        }
        return t;
    }

    private static List<String> splitCols(String line) {
        String[] a = line.split("\\|", -1);
        List<String> res = new ArrayList<>();
        for (int i = 1; i < a.length - 1; i++) res.add(a[i].trim());
        return res;
    }

    private static Double parseCount(String s) {
        String t = s.trim().replace(",", "");
        if (t.isEmpty()) return null;
        double mul = 1;
        char last = Character.toUpperCase(t.charAt(t.length() - 1));
        if (last == 'K') mul = 1e3;
        else if (last == 'M') mul = 1e6;
        else if (last == 'G') mul = 1e9;
        if (mul != 1) t = t.substring(0, t.length() - 1);
        try {
            return Double.parseDouble(t) * mul;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String fmt(double d) {
        return String.format("%,d", Math.round(d));
    }

    // ------------------------------------------------------------------ 메타데이터

    private static boolean tableExists(Connection con, String schema, String tab) {
        try (ResultSet rs = con.getMetaData().getTables(null, schema, tab, new String[]{"TABLE"})) {
            return rs.next();
        } catch (SQLException e) {
            return false;
        }
    }

    private static Map<String, Integer> cols(Connection con, String schema, String tab, Map<String, Map<String, Integer>> cache) {
        return cache.computeIfAbsent(tab, t -> {
            Map<String, Integer> m = new HashMap<>();
            try (ResultSet rs = con.getMetaData().getColumns(null, schema, t, "%")) {
                while (rs.next()) m.put(rs.getString("COLUMN_NAME"), rs.getInt("DATA_TYPE"));
            } catch (SQLException ignored) {
            }
            return m;
        });
    }

    private String resolve(Connection con, String schema, String al, String col, Map<String, String> alias,
                           Set<String> tables, Map<String, Map<String, Integer>> cache) {
        if (al != null) {
            String t = alias.get(al);
            return t != null && cols(con, schema, t, cache).containsKey(col) ? t : null;
        }
        List<String> cands = tables.stream().filter(t -> cols(con, schema, t, cache).containsKey(col)).toList();
        return cands.size() == 1 ? cands.get(0) : null;
    }

    private static boolean isChar(Integer t) {
        return t != null && (t == Types.CHAR || t == Types.VARCHAR || t == Types.LONGVARCHAR
                || t == Types.NCHAR || t == Types.NVARCHAR || t == Types.LONGNVARCHAR);
    }

    private static boolean isDate(Integer t) {
        return t != null && (t == Types.DATE || t == Types.TIMESTAMP || t == Types.TIMESTAMP_WITH_TIMEZONE);
    }

    /** 인덱스 이름 → 컬럼 목록(순서대로) */
    private static Map<String, List<String>> indexes(Connection con, String schema, String tab) {
        Map<String, TreeMap<Integer, String>> tmp = new LinkedHashMap<>();
        try (ResultSet rs = con.getMetaData().getIndexInfo(null, schema, tab, false, true)) {
            while (rs.next()) {
                String n = rs.getString("INDEX_NAME"), c = rs.getString("COLUMN_NAME");
                if (n == null || c == null) continue;
                tmp.computeIfAbsent(n, k -> new TreeMap<>()).put(rs.getInt("ORDINAL_POSITION"), c);
            }
        } catch (SQLException ignored) {
        }
        Map<String, List<String>> res = new LinkedHashMap<>();
        tmp.forEach((k, v) -> res.put(k, new ArrayList<>(v.values())));
        return res;
    }

    private static Long estimateRows(Connection con, String tab, boolean oracle) {
        if (!tab.matches("[A-Z_][A-Z0-9_$#]*")) return null;
        String sql = oracle ? "SELECT num_rows FROM user_tables WHERE table_name = '" + tab + "'"
                : "SELECT ROW_COUNT_ESTIMATE FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = '" + tab + "'";
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            if (rs.next()) {
                long v = rs.getLong(1);
                return rs.wasNull() ? null : v;
            }
        } catch (SQLException ignored) {
        }
        return null;
    }

    private static Long distinct(Connection con, String tab, String col) {
        if (!tab.matches("[A-Z_][A-Z0-9_$#]*") || !col.matches("[A-Z_][A-Z0-9_$#]*")) return null;
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT num_distinct FROM user_tab_col_statistics WHERE table_name = '" + tab + "' AND column_name = '" + col + "'")) {
            if (rs.next()) {
                long v = rs.getLong(1);
                return rs.wasNull() ? null : v;
            }
        } catch (SQLException ignored) {
        }
        return null;
    }

    private static List<Advice> dedupe(List<Advice> in) {
        Set<String> seen = new HashSet<>();
        List<Advice> out = new ArrayList<>();
        for (Advice a : in) if (seen.add(a.level() + "|" + a.title() + "|" + a.detail())) out.add(a);
        return out;
    }
}
