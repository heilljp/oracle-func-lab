# Oracle 함수 학습 (Spring Boot)

Oracle 내장 함수를 **설명 → 예제 실행 → 직접 수정 → 퀴즈** 순서로 익히는 웹 프로그램입니다.
모든 예제는 연결된 DB 에서 실제로 실행됩니다.

## 기능
| 화면 | 설명 |
|---|---|
| 홈 / 검색 | 카테고리별 함수 목록, 함수명·설명 검색 |
| 함수 상세 | 문법, 설명, 주의점, 편집 가능한 예제 + 실행 결과 표 |
| SQL 실습장 | EMP/DEPT 로 자유롭게 SELECT 연습 (Ctrl+Enter 실행) |
| 퀴즈 | "이 SQL 의 결과는?" — 정답은 실제 DB 실행 결과와 비교해 채점, 채점 후 문제별 해설(예제 설명 + 함수 문법/설명/주의점) 표시 |
| 실행계획 분석기 (`/plan`) | SQL 의 **예상** 실행계획(실행 안 함) / **실제** 실행계획(A-Rows, A-Time, Buffers) 확인, 연산별 한글 해설 |
| 💡 튜닝 가이드 | SQL 을 분석해 **필요한 인덱스 제안**(기존 인덱스와 비교)과 개선 포인트를 안내. `/plan`, SQL 실습장, 튜닝 실습에서 사용 |
| 튜닝 실습 (`/tuning`) | 20만 건 샘플 데이터로 나쁜 SQL vs 좋은 SQL(또는 인덱스 없음 vs 있음) 7개 시나리오를 나란히 비교 |
| 예제 자가점검 | 모든 예제를 현재 DB 에서 실행해 성공/실패 표시 (`/selftest`) |

수록 함수: 문자 / 숫자 / 날짜 / 변환 / NULL 처리 / 조건(DECODE, CASE) / 집계 / 분석(윈도우) / Top-N 쿼리(ROWNUM, FETCH FIRST, WITH TIES, 페이징, 그룹별 Top-N, KEEP) — 총 59개, 예제 161개 (Top-N 쿼리 포함)

## 실행 방법

### A. 실제 Oracle 에 연결 (권장)
1. 학습용 계정으로 접속해 `src/main/resources/db/sample-emp.sql` 을 1회 실행 (EMP, DEPT 생성)
2. 접속 정보 설정 (환경변수 또는 `application.yml`)
   ```powershell
   $env:ORACLE_URL = "jdbc:oracle:thin:@//localhost:1521/XEPDB1"
   $env:ORACLE_USER = "scott"
   $env:ORACLE_PASSWORD = "tiger"
   ```
3. 실행
   ```powershell
   .\mvnw.cmd spring-boot:run      # Maven 설치 불필요 (JDK 17 이상만 필요)
   # 또는
   .\mvnw.cmd package; java -jar target/oracle-func-lab-1.0.0.jar
   ```
4. http://localhost:8080

> Oracle 이 없다면 Docker 로 XE 를 띄울 수 있습니다:
> `docker run -d -p 1521:1521 -e ORACLE_PASSWORD=oracle gvenzl/oracle-free` (서비스명 `FREEPDB1`)

### B. Oracle 없이 화면만 확인 (H2 데모)
```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=h2"
```
H2 는 Oracle 호환 모드지만 `INITCAP, MONTHS_BETWEEN, NEXT_DAY, TRUNC(날짜,'MM'), TO_NUMBER, ROLLUP`
등 12개 예제는 실행되지 않습니다. (실제 Oracle 에서는 정상) 학습은 A 방식으로 하세요.

## 실행계획 / 튜닝 실습 사용법
1. 접속 계정에 **실제 실행계획** 조회 권한을 줍니다 (DBA 계정으로 1회):
   ```sql
   GRANT SELECT_CATALOG_ROLE TO sqlp;
   GRANT CREATE TABLE TO sqlp;   -- 튜닝 실습 데이터 생성용 (보통 이미 있음. 테이블스페이스 quota 도 필요)
   ```
   (예상 실행계획은 권한 없이도 됩니다. PLAN_TABLE 은 12c 이상이면 기본 제공)
   역할은 **새 연결부터** 적용되므로, GRANT 후에는 앱을 재시작하세요. `/plan` 의 **🔒 권한 점검** 버튼으로 적용 여부를 확인할 수 있습니다.
2. `/tuning` → **실습 데이터 준비** (T_CUST 1만 건, T_ORDER 20만 건 생성)
3. 시나리오를 펼쳐 **비교 실행** → 예상/실제 실행계획, Buffers(읽은 블록 수)를 비교
   - 시나리오: ① 인덱스 유무 ② 컬럼 가공 ③ 암묵적 형변환 ④ LIKE 앞 와일드카드 ⑤ 조인 방식(힌트) ⑥ 커버링 인덱스 ⑦ Top-N 정렬 제거
   - SQL 을 직접 고쳐서 실험할 수 있고, `/plan` 에서 T_ORDER / T_CUST 로 자유롭게 실험할 수 있습니다.
4. 끝나면 **초기화** 로 실습 테이블과 `IDX_*` 인덱스를 삭제합니다.

> 튜닝 지표는 시간(ms)보다 **Buffers** 를 보세요. 시간은 캐시 상태에 따라 흔들립니다.
> 이 프로그램이 만드는 객체: `T_CUST`, `T_ORDER`, `PK_T_*`, `IDX_*` 뿐입니다.

## 튜닝 가이드 (규칙 기반, 참고용)
SQL 을 **실행하지 않고** 텍스트·DB 메타데이터(컬럼 타입, 기존 인덱스, 행 수)·실행계획을 읽어 안내합니다.
- 🔴🟠 **문제**: SELECT *, 조건절 컬럼 가공(TO_CHAR 등), 암묵적 형변환, LIKE '%…', ROWNUM+ORDER BY 오용, HAVING 오용, Full Scan, 예상/실제 행 수 차이
- 🟠 **인덱스 제안**: WHERE/JOIN 조건 컬럼을 찾아 `CREATE INDEX` 문 제안 (등치·조인 컬럼 → 범위 컬럼 순). 이미 쓸 수 있는 인덱스가 있으면 🟢 로 알려 줌. 1,000행 미만의 작은 테이블은 제안하지 않음
- 🔵 **참고**: 대상 테이블의 현재 인덱스 목록과 행 수, OR/부정 조건/DISTINCT 주의점
- 한계: 정규식 기반의 단순 분석이라 복잡한 SQL(중첩 서브쿼리, 뷰, 동적 SQL)은 놓칠 수 있고, 제안은 항상 실행계획(Buffers)으로 검증하세요.
- 제안 인덱스 이름은 `IX_` 로 시작합니다 (튜닝 실습이 관리하는 `IDX_*` 와 구분).

## 안전장치
- `SELECT` / `WITH` 조회문만 허용, 세미콜론 다중 실행·DML·DDL·`FOR UPDATE`·`DBMS_*` 등 차단 (`SqlGuard`)
- 읽기 전용 커넥션, 쿼리 5초 제한, 결과 200행 제한
- 실습 환경 DDL(테이블/인덱스 생성·삭제)은 사용자 입력이 아니라 서버에 고정된 문장만 실행합니다. 실행계획 분석기도 SELECT/WITH 만 받습니다.
- 그래도 DB 계정은 **조회 권한만 가진 학습용 계정**을 쓰고, 외부에 공개하지 마세요.

## 함수/예제 추가하기
`src/main/resources/functions.json` 에 항목을 추가하면 끝입니다 (재빌드/재시작 필요).
```json
{"id":"my_func","category":"문자 함수","name":"MYFUNC","syntax":"...","summary":"...","notes":"",
 "examples":[{"sql":"SELECT ... FROM DUAL","desc":"설명"}]}
```
결과가 1행 1열인 예제는 자동으로 퀴즈 문제 풀에 들어갑니다.

## 구조
```
com.example.oraclelab
 ├─ FuncCatalog / FuncDoc   functions.json 로드
 ├─ SqlGuard / SqlRunner    안전 검증 + 읽기 전용 실행
 ├─ QuizService             출제·채점
 ├─ PlanService             예상/실제 실행계획 + 연산 해설
 ├─ TuningService           실습 데이터/인덱스 관리, 시나리오 비교 (tuning.json)
 └─ LabController           화면 + /api/run, /api/quiz/*, /api/selftest
 TuningController         /plan, /tuning, /api/plan, /api/tuning/*
```


## SQL 실습장의 실행계획 / AUTOTRACE

`/playground` 의 SQL 입력창 아래 버튼으로 바로 확인할 수 있습니다.

| 버튼 | 내용 |
|---|---|
| 📋 예상 실행계획 | SQL 을 실행하지 않고 EXPLAIN PLAN + DBMS_XPLAN.DISPLAY |
| ▶ 실제 실행계획 | SQL 을 1회 실행, A-Rows / A-Time / Buffers (SELECT_CATALOG_ROLE 필요) |
| 📊 AUTOTRACE | SQL*Plus `SET AUTOTRACE ON` 과 같은 구성: 결과 + 실행계획 + 통계 (consistent gets, physical reads, recursive calls, redo size, SQL*Net 등) |
| 💡 튜닝 가이드 | 필요한 인덱스/개선점 (실행 안 함) |

- AUTOTRACE 통계는 실행 전/후 `V$MYSTAT` 값의 차이로 계산합니다 (`V$MYSTAT`, `V$STATNAME` 조회 권한 필요 → `GRANT SELECT_CATALOG_ROLE TO sqlp;` 후 앱 재시작).
- "결과 행도 표시"를 끄면 SQL*Plus 의 TRACEONLY 처럼 계획·통계만 보여 줍니다.
- 같은 쿼리를 두 번 실행해 보면 첫 실행의 physical reads / recursive calls 가 두 번째에 줄어드는 것을 볼 수 있습니다.
- H2 데모 모드에서는 계획과 rows processed 만 표시됩니다.


## 함수 카탈로그 확장 (88개 함수 / 270개 예제)

집합 연산자(UNION/INTERSECT/MINUS), 조인(INNER/OUTER/SELF/세미·안티/서브쿼리), 계층 쿼리(CONNECT BY, SYS_CONNECT_BY_PATH, 재귀 WITH),
ROLLUP / CUBE / GROUPING SETS, 윈도우 절(ROWS/RANGE), PERCENT_RANK·CUME_DIST·RATIO_TO_REPORT·NTH_VALUE·PERCENTILE_CONT,
REGEXP_LIKE/INSTR/COUNT, INTERVAL/TIMESTAMP, VALIDATE_CONVERSION, PIVOT/UNPIVOT 등을 추가했습니다.

- H2 데모에서 실행되지 않는 Oracle 전용 예제는 `functions.json` 에 `"oracleOnly": true` 로 표시되어 있고,
  자가점검에서는 SKIP, 퀴즈 출제에서는 제외됩니다. 실제 Oracle 에 연결하면 모두 실행/출제됩니다.

## PL/SQL 학습 (`/plsql`, `/plsql/quiz`)

18개 주제(블록, 변수, 제어문, 커서, BULK COLLECT/FORALL, 프로시저, 함수, 컬렉션, 예외, 트리거, 패키지, 동적 SQL, 트랜잭션)를
설명 + 코드 + 예상 출력 + 퀴즈 36문항으로 제공합니다. 데이터는 `src/main/resources/plsql.json` 입니다.

## PL/SQL 실습장 (`/plsql-lab`) — Oracle 전용

프로시저/함수/패키지/트리거/익명 블록을 직접 만들고 실행합니다 (DBMS_OUTPUT 자동 표시, 컴파일 오류는 USER_ERRORS 에서 자동 조회).

- 여러 문장은 `/` 만 적은 줄로 구분합니다 (SQL*Plus 방식). 첫 오류에서 멈춥니다. 한 번 실행 최대 10초(`lab.plsql-timeout-sec`), 40문장.
- **PLAB_ 로 시작하는 객체만** 만들고/바꾸고/지울 수 있습니다. EMP/DEPT 등 원본은 읽기만 가능하며, `PLAB_EMP`(EMP 복사본)로 실습합니다.
- 차단: GRANT/ALTER, DBMS_OUTPUT·DBMS_RANDOM 이외의 DBMS_*, UTL_*, DBA_*/V$ 뷰, 문자열 연결로 만든 동적 SQL(리터럴만 허용), q'[]' 문자열.
- 🧹 버튼으로 PLAB_ 객체를 모두 삭제하고, 🔒 버튼으로 필요한 권한을 점검합니다.
- 필요 권한 (DBA 계정에서, 이미 있으면 생략):

```sql
GRANT CREATE TABLE, CREATE PROCEDURE, CREATE TRIGGER, CREATE SEQUENCE, CREATE VIEW TO sqlp;
ALTER USER sqlp QUOTA UNLIMITED ON USERS;
```

> 안전 검사는 정규식 기반의 학습용 방어선입니다(보안 경계 아님). 운영 DB 계정이 아니라 권한이 제한된 학습용 계정으로 접속하세요.
> H2 데모 모드에서는 실행할 수 없고 [🔎 검증만] 으로 안전 규칙 검사만 할 수 있습니다.

## 화면 설정 (`/settings`)

사이드바의 **⚙ 화면 설정**에서 테마(밝게/어둡게/시스템), 강조 색, 본문·코드 글꼴(목록 선택 또는 직접 입력), 글자 크기, 줄 간격,
본문 최대 너비를 바꿀 수 있습니다. 즉시 적용되며 브라우저(localStorage)에 저장됩니다. 글꼴은 PC 에 설치되어 있어야 적용됩니다.

## access / filter 조건 해설

- 실행계획 분석기·튜닝 실습·SQL 실습장에 **"access 조건 vs filter 조건"** 설명 패널(차이표, 복합 인덱스 예, 함수 가공/LIKE '%값' 사례)을 추가했습니다.
- 실행계획 아래에 **조건(Predicate) 해설 카드**가 자동으로 붙습니다. 각 조건이 어느 단계(Id)에서 access/filter 로 쓰였는지,
  그 의미와 개선 힌트(INTERNAL_FUNCTION=암시적 형변환, 컬럼 가공, 앞 와일드카드, OR 등)를 보여 줍니다. (Oracle 실행계획에서 표시, H2 는 Predicate 정보가 없어 표시되지 않음)

### 설치된 글꼴 감지

화면 설정 하단의 **사용 가능한 글꼴**에서 이 PC 에 설치된 글꼴을 찾아 글꼴 목록에 추가합니다.
- 자동 감지: 자주 쓰는 한글/영문/고정폭 글꼴 약 60종을 화면에서 폭을 비교해 설치 여부를 판단합니다. 기본 목록에는 ✓ / (미설치) 가 표시됩니다.
- **PC 의 모든 글꼴 불러오기**: Chrome / Edge 의 Local Font Access API 사용 (권한 허용 필요). 불러온 글꼴은 "직접 입력" 칸의 자동완성에도 나옵니다.

### 네이버 무료 글꼴

화면 설정에 **네이버 무료 글꼴** 그룹(나눔바른고딕, 나눔명조, 나눔스퀘어/네오/라운드, 나눔바른펜, 나눔손글씨 펜·붓, 마루 부리, 나눔고딕코딩)을 추가했습니다.
설치 여부는 자동 감지되어 표시됩니다. "인터넷에서 나눔 글꼴 불러오기"를 켜면 설치 없이 나눔고딕·나눔고딕코딩·나눔명조·나눔손글씨를 쓸 수 있습니다(인터넷 필요, Google Fonts 경유).
나머지는 PC 에 설치해야 하며, 네이버 글꼴은 글꼴 자체를 판매하는 것을 제외하고 무료로 사용할 수 있습니다(출처 표기 권장).

#### 설치했는데 "미설치"로 나올 때
화면 설정의 **네이버 글꼴 정확히 찾기** 버튼은 브라우저(Chrome/Edge)의 PC 글꼴 목록을 직접 조회해, 이름에 나눔/Nanum/마루가 들어간 글꼴의
**실제 등록 이름**을 보여 주고 목록에 반영합니다. 설치 직후에는 브라우저를 완전히 종료했다가 다시 열어야 인식됩니다.


## 강조 색 직접 지정
화면 설정 > **강조 색**에서 기본 5색 외에 **색 상자(컬러 피커)** 또는 `#RRGGBB` 코드를 직접 입력해 원하는 색을 쓸 수 있습니다. 연한 배경색(hover·칩)은 선택한 색에서 자동 계산되고(밝은/어두운 테마 각각), 노랑처럼 밝은 색을 고르면 버튼 글자가 자동으로 어두운 색으로 바뀝니다. 설정은 브라우저(localStorage)에 저장되며 "기본값으로 되돌리기"로 초기화됩니다.


## 다크 테마 가독성 보정
배울 점·진단 항목·AUTOTRACE 옵션 등 밝은 배경이 고정돼 다크 테마에서 글자가 안 보이던 상자를 어두운 배경으로 바꿨고, 활성 메뉴 글자색도 보정했습니다. 다크 테마의 모든 주요 화면을 대비 검사(명암비 3 미만 0건)로 확인했습니다.


## 이론 정리 (정규화)
사이드바 **📚 이론 정리** 메뉴. `theory.json` 에 주제를 추가하면 메뉴·목록에 자동 반영됩니다(주제 → 절(문단/표/예시) → 핵심 요약 → 확인 퀴즈).
현재 분류 **정규화** 8개 주제: 정규화 개요(이상 현상·함수적 종속), 1NF, 2NF, 3NF, BCNF, 4NF·5NF, 반정규화, 한눈에 정리. 퀴즈 24문항은 주제 페이지 아래에서 바로 풀 수 있습니다.
새 이론 분류를 추가하려면 `theory.json` 배열에 `{id, category, title, summary, sections[], keypoints[], quiz[]}` 를 이어 붙이면 됩니다. `TheoryCatalogTest` 가 id 중복·정답 번호 범위를 점검합니다.


## Eclipse 에서 열기
표준 Maven 프로젝트라서 별도 Eclipse 설정 파일 없이 가져올 수 있습니다 (`.project`/`.classpath` 는 Eclipse 가 만들어 줍니다).

**준비**: JDK 17 이상, Eclipse IDE for Enterprise Java and Web Developers (또는 m2e 가 들어 있는 Eclipse 2023-09 이후).
1. `File > Import > Maven > Existing Maven Projects` → Root Directory 로 **pom.xml 이 있는 폴더**를 선택 → Finish.
   (폴더가 `oracle-func-lab\oracle-func-lab` 처럼 겹쳐 있지 않은지 확인하세요.)
2. 첫 가져오기는 라이브러리를 내려받느라 몇 분 걸립니다. 우측 아래 진행 표시가 끝날 때까지 기다리세요.
3. `Window > Preferences > Java > Installed JREs` 에서 **JDK 17 이상**이 기본으로 잡혀 있는지 확인 (JRE 만 있으면 컴파일이 안 됩니다).
4. 실행: `src/main/java/com/example/oraclelab/OracleFuncLabApplication.java` 우클릭 → `Run As > Java Application`.
   - Oracle 없이 화면만 보려면 `Run > Run Configurations > Arguments > Program arguments` 에 `--spring.profiles.active=h2`.
   - Oracle 접속 정보는 `Environment` 탭에 `ORACLE_URL`, `ORACLE_USER`, `ORACLE_PASSWORD` 로 넣거나 `application.yml` 을 수정.
   - 콘솔 한글이 깨지면 같은 화면 `Common > Encoding` 을 `UTF-8` 로.
5. 접속: http://localhost:8080

**문제 해결**
- `Unresolved compilation problems` 나 클래스가 없다는 오류: `Project > Clean...` 후, 프로젝트 우클릭 `Maven > Update Project...` (Alt+F5, *Force Update* 체크). 그래도 같으면 `target` 폴더를 지우고 다시 빌드.
- 빨간 X 가 `pom.xml` 에 뜸: 대개 인터넷/프록시 문제로 라이브러리를 못 받은 것입니다. `Maven > Update Project` 를 다시 실행.
- 한글이 깨져 보임: `Window > Preferences > General > Workspace > Text file encoding` 을 `UTF-8` 로.
- 터미널에서 실행하려면 Eclipse 와 상관없이 `.\mvnw.cmd clean spring-boot:run` 으로도 됩니다.


## 용어 사전
사이드바 **📖 용어 사전**: 모델링·정규화, SQL 기본, 조인·서브쿼리, 옵티마이저·실행계획, 인덱스, 튜닝·조인 방식, 트랜잭션·락, 오라클 구조, PL/SQL 분류의 용어 119개를 가나다 순으로 정리했습니다. 검색(용어·영문·설명), 분류 필터, 관련 용어 클릭 이동을 지원합니다.
용어를 추가하려면 `glossary.json` 배열에 `{term, en, category, def, tip, related[]}` 를 이어 붙이면 됩니다. `GlossaryCatalogTest` 가 용어 중복과 관련 용어 오타를 점검합니다.


## 다크 테마 링크 색
다크 테마에서는 강조색이 어두운 배경에서 흐려 보이지 않도록, 링크·강조 글자에 쓰는 색(--accent-text)을 자동으로 밝게 보정합니다 (버튼·활성 메뉴 배경은 선택한 강조색 그대로).


## 용어 사전: 상세 설명
용어 항목에는 선택 필드 `detail`(상세 설명 문단 배열)과 `example`(예시 코드/표)을 넣을 수 있습니다. 현재 **이행 함수 종속**에 성립 조건, 쉬운 해석, 문제점, 해결, 부분 종속과의 차이, 함정, 찾는 요령과 예제를 넣었습니다. 다른 용어도 같은 방식으로 늘릴 수 있습니다.


## 용어 사전: 데이터로 확인하기
용어 항목의 선택 필드 `demo`(제목·설명·SQL 목록)를 넣으면 그 용어 안에서 EMP/DEPT 데이터에 SQL 을 바로 실행해 볼 수 있습니다. **이행 함수 종속**에 7단계(합친 모습 → 중복 확인 → 종속 성립 검증 → 갱신/삽입 이상 재현 → 분해 후 복원)를 넣었습니다. Oracle 과 H2 모두 EMP/DEPT 로 동작합니다.


## 용어 사전: 부분 함수 종속 실습
**부분 함수 종속**에도 8단계 실습 SQL 을 추가했습니다. EMP/DEPT 에는 복합키 테이블이 없어서 주문상세(주문번호, 상품코드, 상품명, 단가, 수량) 예제 데이터를 SQL 안에 `WITH ... FROM dual` 로 직접 넣었습니다(테이블 생성 불필요, Oracle/H2 모두 동작). 합친 모습 → 중복 → 종속 검증 → 완전 종속과 비교 → 갱신/삽입/삭제 이상 재현 → 분해 후 복원 순서입니다.


## 용어 사전: BCNF 실습
**보이스-코드 정규형(BCNF)** 에 9단계 실습 SQL 을 추가했습니다. 수강(학생, 과목, 교수) 예제 데이터를 SQL 안에 `WITH ... FROM dual` 로 넣어, 후보키 찾기 → 결정자 검증 → 갱신/삽입/삭제 이상 재현 → 결정자 기준 분해와 복원 → **분해의 단점(종속성 보존 실패)** 까지 직접 확인합니다.


## 용어 사전: 다치 종속(4NF) 실습
**다치 종속**에 상세 설명과 8단계 실습 SQL 을 추가했고, 연결되는 **제4정규형 / 제5정규형 / 조인 종속** 용어도 새로 넣었습니다(용어 123개). 사원의 기술·언어가 서로 독립인 예제(21행)로 조합 폭발 → 다치 종속 검증 → BCNF 는 이미 만족함 → 추가/삭제 시 불일치 → 4NF 분해(21행 → 16행)와 복원을 확인합니다. 예제 데이터는 SQL 안에서 만들어 테이블 생성이 필요 없습니다.


## 이론 정리: 직접 실행해 보기
정규화 이론 정리 8개 주제 모두에 **📊 직접 실행해 보기** 블록(총 56개 SQL)을 넣었습니다. `theory.json` 주제의 선택 필드 `demo`(제목·설명·SQL 목록)로 추가하며, 예제 데이터는 EMP/DEPT 또는 SQL 안의 `WITH ... FROM dual` 로 만들어 테이블 생성이 필요 없습니다.
- 정규화 개요(이상 현상 3종), 1NF(원자성 검사·행 분리), 2NF/3NF/BCNF/4NF(용어 사전의 실습과 동일), 5NF(조인 종속: 두 개만 조인하면 가짜 행이 생김), 반정규화(파생 컬럼·중복 컬럼과 동기화 불일치), 한눈에 정리(비정규 → 1NF → 2NF → 3NF → 조인으로 복원).
- `DemoSqlTest` 가 이론·용어 사전의 모든 실습 SQL 을 H2 에서 실행해 오류가 없는지, 핵심 결과가 설명과 맞는지 점검합니다.

## 용어 사전: 슈퍼타입/서브타입
`슈퍼타입/서브타입` 항목에 상세 설명(개념·배타/포함 제약·구현 방식 3가지와 선택 기준·함정), 구조 예시, 실행 가능한 SQL 9개를 추가했습니다. 통합 / 개별 테이블 / 1:1 연결 방식을 같은 데이터로 비교하고, 배타적 관계 위반을 찾는 검증 쿼리도 포함합니다.

## Oracle 예약어 주의
실습 SQL 의 별칭(WITH 이름, 컬럼 별칭)에 `raw`, `level`, `size`, `date` 같은 Oracle 예약어를 쓰면 H2 에서는 돌아가도 Oracle 에서는 ORA-00903 이 납니다. `DemoSqlTest.noOracleReservedWordAliases` 가 이를 막습니다.

## 용어 사전: 실습 쿼리 확대
실행 가능한 SELECT 로 보여 줄 수 있는 용어 49개에 **직접 실행해 보기** 예제(총 188개 블록)를 붙였습니다. SQL 기본(NULL·NVL·그룹 함수·GROUP BY·HAVING·WHERE·윈도우 함수·RANK·ROW_NUMBER·ROWNUM·집합 연산자), 조인·서브쿼리, 키·무결성·함수적 종속, 선택도·카디널리티·통계, Top-N·세미 조인, 정규화 계열(이론 정리의 실습 재사용)입니다.
- 제목에 "오류" 가 들어간 예제는 오류가 나는 것을 보여 주려는 쿼리이며, `DemoSqlTest` 는 이런 예제가 실제로 실패하는지도 확인합니다.
- DDL/DML/COMMIT·락·실행계획·인덱스·PL/SQL 처럼 SELECT/WITH 로 실행할 수 없는 용어는 설명·예시만 있습니다.
