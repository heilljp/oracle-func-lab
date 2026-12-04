// ---- 공통: SQL 실행 + 결과 표 렌더링 ----
async function postJson(url, body) {
    const res = await fetch(url, {
        method: 'POST',
        headers: {'Content-Type': 'application/json'},
        body: JSON.stringify(body)
    });
    return res.json();
}

function renderResult(out, data) {
    out.innerHTML = '';
    if (!data.ok) {
        const e = document.createElement('div');
        e.className = 'err';
        e.textContent = data.error;
        out.appendChild(e);
        return;
    }
    const table = document.createElement('table');
    table.className = 'grid';
    const thead = table.createTHead().insertRow();
    data.columns.forEach(c => {
        const th = document.createElement('th');
        th.textContent = c;
        thead.appendChild(th);
    });
    const tbody = table.createTBody();
    data.rows.forEach(r => {
        const tr = tbody.insertRow();
        r.forEach(v => {
            const td = tr.insertCell();
            if (v === null) {
                td.textContent = 'NULL';
                td.className = 'null';
            } else {
                td.textContent = v;
                if (/^-?\d+(\.\d+)?$/.test(v)) td.className = 'num';
            }
        });
    });
    out.appendChild(table);
    const meta = document.createElement('div');
    meta.className = 'meta';
    meta.textContent = data.rows.length + '행' + (data.truncated ? ' (이후 행은 생략됨)' : '') + ' · ' + data.elapsedMs + 'ms';
    out.appendChild(meta);
}

async function runBlock(block) {
    const sql = block.querySelector('textarea.sql').value;
    const out = block.querySelector('.out');
    out.textContent = '실행 중…';
    try {
        renderResult(out, await postJson('/api/run', {sql}));
    } catch (e) {
        renderResult(out, {ok: false, error: '서버 연결 오류: ' + e.message});
    }
}

document.addEventListener('click', ev => {
    const run = ev.target.closest('button.run');
    if (run) runBlock(run.closest('.example'));
    const reset = ev.target.closest('button.reset');
    if (reset) {
        const block = reset.closest('.example');
        const ta = block.querySelector('textarea.sql');
        const out = block.querySelector('.out');
        const changed = ta.value !== reset.dataset.orig;
        ta.value = reset.dataset.orig;
        // 이전 실행 결과를 지우고, 되돌렸다는 것을 눈에 보이게 알려 준다
        out.innerHTML = '';
        const m = document.createElement('div');
        m.className = 'meta';
        m.textContent = changed ? '↺ 원래 SQL 로 되돌렸습니다. (▶ 실행으로 결과를 다시 확인하세요)' : '이미 원래 SQL 입니다.';
        out.appendChild(m);
        ta.classList.remove('flash');
        void ta.offsetWidth;   // 애니메이션 재시작
        ta.classList.add('flash');
        setTimeout(() => { if (out.firstChild === m) out.innerHTML = ''; }, 3000);
    }
});
document.addEventListener('keydown', ev => {
    if (ev.ctrlKey && ev.key === 'Enter' && ev.target.matches('textarea.sql')) {
        runBlock(ev.target.closest('.example'));
    }
});

// ---- 퀴즈 ----
(function () {
    const root = document.getElementById('quiz');
    if (!root) return;
    const $ = id => document.getElementById(id);
    let current = null, tried = 0, right = 0, answered = false;

    async function loadNext() {
        const cat = $('category').value;
        const res = await fetch('/api/quiz/next?category=' + encodeURIComponent(cat)).then(r => r.json());
        if (!res.ok) {
            alert(res.error);
            return;
        }
        current = res;
        answered = false;
        $('qsql').textContent = res.sql;
        $('qfunc').textContent = res.func + ' (' + res.category + ')';
        $('qfunc').href = '/function/' + res.funcId;
        $('answer').value = '';
        $('answer').disabled = false;
        $('feedback').textContent = '';
        $('feedback').className = '';
        $('next').hidden = true;
        $('explain').hidden = true;
        $('submit').disabled = false;
        $('skip').disabled = false;
        $('qbox').hidden = false;
        $('start').hidden = true;
        $('answer').focus();
    }

    async function grade(giveUp) {
        if (!current || answered) return;
        const res = await postJson('/api/quiz/check', {funcId: current.funcId, sql: current.sql, answer: giveUp ? '\u0000' : $('answer').value});
        if (!res.ok) {
            $('feedback').textContent = res.error;
            $('feedback').className = 'bad';
            return;
        }
        answered = true;
        $('submit').disabled = true;
        $('skip').disabled = true;
        $('answer').disabled = true;
        $('next').hidden = false;
        const fb = $('feedback');
        if (giveUp) {
            fb.textContent = '정답: ' + res.actual;
            fb.className = 'bad';
        } else {
            tried++;
            if (res.correct) right++;
            $('tried').textContent = tried;
            $('right').textContent = right;
            fb.textContent = res.correct ? '✅ 정답입니다! (' + res.actual + ')' : '❌ 오답 — 정답: ' + res.actual;
            fb.className = res.correct ? 'ok' : 'bad';
        }
        showExplain(res);
    }

    function showExplain(res) {
        $('exp-desc').textContent = res.desc ? '이 문제: ' + res.desc : '';
        $('exp-desc').hidden = !res.desc;
        $('exp-syntax').textContent = res.syntax;
        $('exp-summary').textContent = res.summary;
        $('exp-notes').textContent = res.notes ? '💡 ' + res.notes : '';
        $('exp-notes').hidden = !res.notes;
        $('exp-link').href = '/function/' + current.funcId;
        $('explain').hidden = false;
    }

    $('start').addEventListener('click', loadNext);
    $('next').addEventListener('click', loadNext);
    $('submit').addEventListener('click', () => grade(false));
    $('skip').addEventListener('click', () => grade(true));
    $('answer').addEventListener('keydown', e => {
        if (e.key === 'Enter') grade(false);
    });
    $('category').addEventListener('change', () => {
        if (!$('qbox').hidden) loadNext();
    });
})();

// ---- 자가점검 ----
(function () {
    const root = document.getElementById('selftest');
    if (!root) return;
    fetch('/api/selftest').then(r => r.json()).then(list => {
        const tbody = document.querySelector('#stbl tbody');
        let okCount = 0;
        list.forEach(item => {
            const tr = tbody.insertRow();
            const st = tr.insertCell();
            st.textContent = item.skipped ? 'SKIP' : (item.ok ? 'OK' : 'FAIL');
            st.className = item.ok ? 'st-ok' : 'st-bad';
            tr.insertCell().textContent = item.func;
            const sqlCell = tr.insertCell();
            sqlCell.textContent = item.sql;
            sqlCell.style.fontFamily = 'Consolas, monospace';
            tr.insertCell().textContent = item.ok ? item.preview : item.error;
            if (item.ok) okCount++;
        });
        document.getElementById('summary').textContent =
            '전체 ' + list.length + '개 중 성공 ' + okCount + '개(Oracle 전용 건너뜀 ' + list.filter(i => i.skipped).length + '개 포함), 실패 ' + (list.length - okCount) + '개';
        document.getElementById('stbl').hidden = false;
    });
})();

// ---- 실행계획 공통 렌더링 ----
function esc(s) {
    return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

function colorPlanLine(line) {
    const e = esc(line);
    if (/TABLE ACCESS FULL/.test(line)) return '<span class="full">' + e + '</span>';
    if (/INDEX (UNIQUE|RANGE) SCAN|INDEX FULL SCAN|INDEX FAST FULL SCAN|INDEX SKIP SCAN/.test(line)) return '<span class="idx">' + e + '</span>';
    if (/HASH JOIN|NESTED LOOPS|MERGE JOIN|SORT ORDER BY|STOPKEY/.test(line)) return '<span class="join">' + e + '</span>';
    if (/^\s*\d+ - (access|filter)/.test(line)) return '<span class="pred">' + e + '</span>';
    return e;
}

// ---- 튜닝 가이드 ----
function mergeAdvice() {
    const seen = new Set(), out = [];
    Array.from(arguments).forEach(list => (list || []).forEach(a => {
        const k = a.level + '|' + a.title + '|' + a.detail;
        if (!seen.has(k)) {
            seen.add(k);
            out.push(a);
        }
    }));
    const order = ['bad', 'warn', 'info', 'ok'];
    return out.sort((x, y) => order.indexOf(x.level) - order.indexOf(y.level));
}

function renderAdvice(el, list, title) {
    if (!list || !list.length) return;
    const box = document.createElement('div');
    box.className = 'advice';
    const h = document.createElement('h4');
    h.textContent = title || '🛠 튜닝 가이드 (규칙 기반 참고용)';
    box.appendChild(h);
    const icon = {bad: '🔴', warn: '🟠', info: '🔵', ok: '🟢'};
    list.forEach(a => {
        const d = document.createElement('div');
        d.className = 'adv-item ' + a.level;
        const t = document.createElement('div');
        t.className = 'adv-title';
        t.textContent = (icon[a.level] || '•') + ' ' + a.title;
        d.appendChild(t);
        if (a.detail) {
            const p = document.createElement('div');
            p.className = 'adv-detail';
            p.textContent = a.detail;
            d.appendChild(p);
        }
        if (a.sql) {
            const pre = document.createElement('pre');
            pre.className = 'syntax';
            pre.textContent = a.sql + ';';
            d.appendChild(pre);
        }
        box.appendChild(d);
    });
    el.appendChild(box);
}

function renderPlan(el, r, title, opts) {
    if (title) {
        const h = document.createElement('h4');
        h.textContent = title;
        el.appendChild(h);
    }
    const m = document.createElement('div');
    m.className = 'metrics';
    const add = (k, v) => {
        if (v === null || v === undefined) return;
        const d = document.createElement('div');
        d.className = 'metric';
        d.innerHTML = k + ' <b>' + esc(String(v)) + '</b>';
        m.appendChild(d);
    };
    add('Cost', r.cost);
    add('실행 시간(ms)', r.elapsedMs);
    add('조회 행 수', r.rows);
    add('Plan hash', r.planHash);
    if (m.children.length) el.appendChild(m);
    if (r.note) {
        const n = document.createElement('div');
        n.className = 'note';
        n.textContent = r.note;
        el.appendChild(n);
    }
    const pre = document.createElement('pre');
    pre.className = 'plan';
    pre.innerHTML = r.lines.map(colorPlanLine).join('\n');
    el.appendChild(pre);
    if (r.findings && r.findings.length) {
        const dl = document.createElement('dl');
        dl.className = 'findings';
        r.findings.forEach(f => {
            const dt = document.createElement('dt');
            dt.textContent = f.op;
            const dd = document.createElement('dd');
            dd.textContent = f.explain;
            dl.appendChild(dt);
            dl.appendChild(dd);
        });
        el.appendChild(dl);
    }
    renderPredicates(el, r.lines);
    if (!opts || opts.advice !== false) renderAdvice(el, r.advice);
}

// 예제/실습장: 튜닝 가이드 버튼
document.addEventListener('click', async ev => {
    const btn = ev.target.closest('button.advise');
    if (!btn) return;
    const block = btn.closest('.example');
    const adv = block.querySelector('.adv');
    adv.textContent = '분석 중…';
    const res = await postJson('/api/advise', {sql: block.querySelector('textarea.sql').value});
    adv.innerHTML = '';
    if (!res.ok) {
        const e = document.createElement('div');
        e.className = 'err';
        e.textContent = res.error;
        adv.appendChild(e);
        return;
    }
    renderAdvice(adv, res.advice);
});

// ---- 실행계획 분석기 ----
(function () {
    const page = document.getElementById('planpage');
    if (!page) return;
    async function go(mode) {
        const out = document.getElementById('planout');
        out.textContent = (mode === 'ACTUAL' ? '실행 중…' : '계획 생성 중…');
        const res = await postJson('/api/plan', {sql: document.getElementById('plansql').value, mode});
        out.innerHTML = '';
        if (!res.ok) {
            const e = document.createElement('div');
            e.className = 'err';
            e.textContent = res.error;
            out.appendChild(e);
            return;
        }
        renderPlan(out, res.plan, mode === 'ACTUAL' ? '실제 실행계획' : '예상 실행계획');
    }
    document.getElementById('btn-check').addEventListener('click', async () => {
        const out = document.getElementById('checkout');
        out.textContent = '점검 중…';
        const res = await fetch('/api/plan/check').then(r => r.json());
        out.innerHTML = '';
        if (!res.ok) {
            const e = document.createElement('div');
            e.className = 'err';
            e.textContent = res.error;
            out.appendChild(e);
            return;
        }
        const t = document.createElement('table');
        t.className = 'grid';
        res.checks.forEach(c => {
            const tr = t.insertRow();
            const st = tr.insertCell();
            st.textContent = c.ok ? '✅' : '❌';
            tr.insertCell().textContent = c.name;
            const d = tr.insertCell();
            d.textContent = c.detail;
            if (!c.ok) d.className = 'st-bad';
        });
        out.appendChild(t);
        const vChecks = res.checks.filter(c => c.name.startsWith('V$'));
        const sum = document.createElement('div');
        sum.className = 'meta';
        if (vChecks.length === 0) {
            sum.textContent = '→ 점검하지 못했습니다 (Oracle 에 연결된 상태에서 다시 실행하세요).';
        } else if (vChecks.every(c => c.ok)) {
            sum.textContent = '→ ✅ 실제 실행계획과 AUTOTRACE 를 사용할 수 있습니다.';
        } else {
            sum.textContent = '→ ❌ 항목을 해결하기 전에는 실제 실행계획/AUTOTRACE 통계가 동작하지 않습니다 (예상 실행계획은 가능).';
        }
        out.appendChild(sum);
    });
    document.getElementById('btn-advise').addEventListener('click', async () => {
        const out = document.getElementById('planout');
        out.textContent = '분석 중…';
        const res = await postJson('/api/advise', {sql: document.getElementById('plansql').value});
        out.innerHTML = '';
        if (!res.ok) {
            const e = document.createElement('div');
            e.className = 'err';
            e.textContent = res.error;
            out.appendChild(e);
            return;
        }
        renderAdvice(out, res.advice);
    });
    document.getElementById('btn-est').addEventListener('click', () => go('ESTIMATED'));
    document.getElementById('btn-act').addEventListener('click', () => go('ACTUAL'));
})();

// ---- 튜닝 실습 ----
(function () {
    const page = document.getElementById('tuningpage');
    if (!page) return;
    const msg = document.getElementById('envmsg');

    function showErr(text) {
        msg.innerHTML = '';
        const e = document.createElement('div');
        e.className = 'err';
        e.textContent = text;
        msg.appendChild(e);
    }

    function showStatus(st) {
        const el = document.getElementById('envstatus');
        if (st.ready) {
            el.className = 'ready';
            el.textContent = '✅ 준비됨 — T_ORDER ' + st.orderRows.toLocaleString() + '건, T_CUST ' + st.custRows.toLocaleString()
                + '건 · 현재 인덱스: ' + (st.indexes.length ? st.indexes.join(', ') : '(없음)');
        } else {
            el.className = '';
            el.textContent = '아직 실습 데이터가 없습니다. 아래 버튼으로 준비하세요.';
        }
    }

    async function refresh() {
        const st = await fetch('/api/tuning/status').then(r => r.json());
        if (st.ok) showStatus(st); else showErr(st.error);
    }

    async function envAction(url, btn, busy) {
        msg.innerHTML = '';
        const old = btn.textContent;
        btn.disabled = true;
        btn.textContent = busy;
        try {
            const res = await fetch(url, {method: 'POST'}).then(r => r.json());
            if (res.ok) showStatus(res); else showErr(res.error);
        } catch (e) {
            showErr('서버 오류: ' + e.message);
        } finally {
            btn.disabled = false;
            btn.textContent = old;
        }
    }

    document.getElementById('btn-setup').addEventListener('click', ev =>
        envAction('/api/tuning/setup', ev.target, '⏳ 데이터 생성 중… (잠시만)'));
    document.getElementById('btn-reset').addEventListener('click', ev => {
        if (confirm('T_CUST, T_ORDER 테이블과 실습 인덱스를 삭제합니다. 계속할까요?'))
            envAction('/api/tuning/reset', ev.target, '삭제 중…');
    });

    document.querySelectorAll('details.scn .compare').forEach(btn => {
        btn.addEventListener('click', async () => {
            const sc = btn.closest('details.scn');
            const out = sc.querySelector('.cmpout');
            const sqls = Array.from(sc.querySelectorAll('textarea.vsql')).map(t => t.value);
            out.textContent = '⏳ 실행 중… (인덱스 준비 → 예상 계획 → 실제 실행)';
            btn.disabled = true;
            try {
                const res = await postJson('/api/tuning/compare', {id: sc.dataset.id, sqls});
                out.innerHTML = '';
                if (!res.ok) {
                    const e = document.createElement('div');
                    e.className = 'err';
                    e.textContent = res.error;
                    out.appendChild(e);
                    return;
                }
                const grid = document.createElement('div');
                grid.className = 'cmpgrid';
                res.variants.forEach(v => {
                    const col = document.createElement('div');
                    col.className = 'cmpcol';
                    const h = document.createElement('h4');
                    h.textContent = v.label;
                    col.appendChild(h);
                    if (v.error) {
                        const e = document.createElement('div');
                        e.className = 'err';
                        e.textContent = v.error;
                        col.appendChild(e);
                    } else {
                        renderPlan(col, v.estimated, '예상 실행계획', {advice: false});
                        renderPlan(col, v.actual, '실제 실행계획 (Buffers 확인)', {advice: false});
                        renderAdvice(col, mergeAdvice(v.estimated.advice, v.actual.advice));
                    }
                    grid.appendChild(col);
                });
                out.appendChild(grid);
                refresh();
            } catch (e) {
                out.textContent = '서버 오류: ' + e.message;
            } finally {
                btn.disabled = false;
            }
        });
    });

    refresh();
})();

// ---- 사이드바: 현재 메뉴 색 표시 + 그룹 열림/닫힘 상태 유지 ----
(function () {
    const side = document.querySelector('.sidebar');
    if (!side) return;
    const path = location.pathname;
    side.querySelectorAll('.mainnav a, .cat a, .footlink').forEach(a => {
        try {
            if (new URL(a.href).pathname === path) a.classList.add('active');
        } catch (e) { /* ignore */ }
    });
    let saved = {};
    try {
        saved = JSON.parse(localStorage.getItem('menuOpen') || '{}');
    } catch (e) { /* ignore */ }
    side.querySelectorAll('.cat details').forEach(d => {
        const key = d.querySelector('summary').dataset.key;
        if (key in saved) d.open = saved[key];
        if (d.querySelector('a.active')) {
            d.open = true;                       // 선택된 메뉴가 있는 그룹은 항상 열어 둠
            d.classList.add('has-active');
        }
        d.addEventListener('toggle', () => {
            saved[key] = d.open;
            try {
                localStorage.setItem('menuOpen', JSON.stringify(saved));
            } catch (e) { /* ignore */ }
        });
    });
    // 선택된 메뉴가 사이드바 화면 밖이면 보이도록 스크롤
    const act = side.querySelector('.cat a.active');
    if (act) act.scrollIntoView({block: 'nearest'});
})();

// ---- SQL 실습장: 실행계획 / AUTOTRACE ----
(function () {
    const STAT_HELP = {
        'consistent gets': '논리적으로 읽은 블록 수(버퍼 캐시 포함). 튜닝의 핵심 지표 — 이 값을 줄이는 것이 목표입니다.',
        'db block gets': '현재(current) 모드로 읽은 블록 수. 주로 DML 이나 세그먼트 헤더 접근에서 늘어납니다.',
        'physical reads': '디스크에서 실제로 읽은 블록 수. 캐시에 있으면 0 이라, 같은 쿼리를 다시 실행하면 줄어듭니다.',
        'recursive calls': '쿼리 처리를 위해 내부적으로 실행된 SQL 수(주로 하드 파싱). 두 번째 실행부터 줄어듭니다.',
        'redo size': '생성된 redo 크기. SELECT 는 보통 0 입니다.',
        'bytes sent via SQL*Net to client': '클라이언트로 보낸 데이터량. 컬럼/행이 많을수록 늘어납니다 (SELECT * 주의).',
        'bytes received via SQL*Net from client': '클라이언트로부터 받은 데이터량(SQL 문장 등).',
        'SQL*Net roundtrips to/from client': '클라이언트와 주고받은 횟수. 한 번에 가져오는 행 수(fetch size)가 작을수록 늘어납니다.',
        'sorts (memory)': '메모리에서 수행한 정렬 횟수.',
        'sorts (disk)': '디스크를 쓰는 정렬 횟수. 0 이 아니면 메모리가 부족한 큰 정렬입니다.',
        'rows processed': '처리(조회)된 행 수.'
    };

    function renderAutotrace(el, t) {
        el.innerHTML = '';
        if (t.result) {
            const h = document.createElement('h4');
            h.textContent = '결과';
            el.appendChild(h);
            const box = document.createElement('div');
            box.className = 'out';
            el.appendChild(box);
            renderResult(box, Object.assign({ok: true}, t.result));
        }
        renderPlan(el, t.plan, 'Execution Plan (예상)', {advice: false});

        const h2 = document.createElement('h4');
        h2.textContent = 'Statistics';
        el.appendChild(h2);
        const pre = document.createElement('pre');
        pre.className = 'plan';
        const names = Object.keys(t.stats);
        pre.textContent = names.map(n => String(t.stats[n]).padStart(14) + '  ' + n).join('\n');
        el.appendChild(pre);

        const gets = t.stats['consistent gets'];
        const rows = t.stats['rows processed'];
        if (gets !== undefined && rows > 0) {
            const per = (gets / rows).toFixed(1);
            const m = document.createElement('div');
            m.className = 'metrics';
            m.innerHTML = '<div class="metric">행 1건당 논리 읽기 <b>' + per + '</b> 블록</div>'
                + '<div class="metric">실행 시간 <b>' + t.elapsedMs + '</b> ms</div>';
            el.appendChild(m);
            const tip = document.createElement('div');
            tip.className = 'note small-note';
            tip.textContent = '경험적 기준: 행 1건당 수 블록 이내면 인덱스를 잘 타는 것이고, 수십~수백 블록이면 필요 이상으로 많이 읽는 것입니다. '
                + '전체 건수가 많은 집계 쿼리는 해당되지 않을 수 있습니다.';
            el.appendChild(tip);
        }
        if (t.note) {
            const n = document.createElement('div');
            n.className = 'note';
            n.textContent = t.note;
            el.appendChild(n);
        }
        const dl = document.createElement('dl');
        dl.className = 'findings';
        names.forEach(n => {
            if (!STAT_HELP[n]) return;
            const dt = document.createElement('dt');
            dt.textContent = n;
            const dd = document.createElement('dd');
            dd.textContent = STAT_HELP[n];
            dl.appendChild(dt);
            dl.appendChild(dd);
        });
        el.appendChild(dl);
        renderAdvice(el, t.plan.advice);
    }

    document.addEventListener('click', async ev => {
        const b = ev.target.closest('button.pl-est, button.pl-act, button.pl-trace');
        if (!b) return;
        const block = b.closest('.example');
        const adv = block.querySelector('.adv');
        const sql = block.querySelector('textarea.sql').value;
        const buttons = block.querySelectorAll('.actions button');
        buttons.forEach(x => x.disabled = true);
        adv.textContent = b.classList.contains('pl-est') ? '계획 생성 중…' : '실행 중…';
        try {
            let res;
            if (b.classList.contains('pl-trace')) {
                res = await postJson('/api/autotrace', {sql, showRows: block.querySelector('.showrows').checked});
            } else {
                res = await postJson('/api/plan', {sql, mode: b.classList.contains('pl-act') ? 'ACTUAL' : 'ESTIMATED'});
            }
            if (!res.ok) {
                adv.innerHTML = '';
                const e = document.createElement('div');
                e.className = 'err';
                e.textContent = res.error;
                adv.appendChild(e);
                return;
            }
            if (res.trace) renderAutotrace(adv, res.trace);
            else {
                adv.innerHTML = '';
                renderPlan(adv, res.plan, b.classList.contains('pl-act') ? '실제 실행계획' : '예상 실행계획');
            }
        } catch (e) {
            adv.textContent = '서버 오류: ' + e.message;
        } finally {
            buttons.forEach(x => x.disabled = false);
        }
    });
})();

// ---- PL/SQL 퀴즈 ----
(function () {
    const root = document.getElementById('plquiz');
    if (!root) return;
    let right = 0, tried = 0, current = null, answered = false;
    const $ = id => document.getElementById(id);

    async function nextQ() {
        const cat = $('plcategory').value;
        const topic = root.dataset.topic || '';
        const res = await (await fetch('/api/plsql/quiz/next?category=' + encodeURIComponent(cat) + '&topic=' + encodeURIComponent(topic))).json();
        if (!res.ok) { $('plbox').hidden = false; $('plq').textContent = res.error; $('plchoices').innerHTML = ''; return; }
        current = res; answered = false;
        $('plbox').hidden = false; $('plstart').hidden = true;
        $('pltopic').textContent = res.category + ' · ' + res.topic;
        $('plq').textContent = res.q;
        $('plfeedback').innerHTML = ''; $('plexplain').hidden = true; $('plnext').hidden = true;
        const box = $('plchoices'); box.innerHTML = '';
        res.choices.forEach((c, i) => {
            const b = document.createElement('button');
            b.type = 'button'; b.textContent = (i + 1) + '. ' + c;
            b.addEventListener('click', () => choose(i));
            box.appendChild(b);
        });
    }

    async function choose(i) {
        if (answered) return;
        answered = true; tried++;
        const r = await postJson('/api/plsql/quiz/check', {qid: current.qid, choice: i});
        const btns = $('plchoices').querySelectorAll('button');
        btns.forEach(b => b.disabled = true);
        if (!r.ok) { $('plfeedback').textContent = r.error; return; }
        btns[r.answer].classList.add('right');
        if (r.correct) right++; else btns[i].classList.add('wrong');
        $('plfeedback').innerHTML = r.correct ? '<b style="color:#067647">✅ 정답입니다!</b>'
            : '<b style="color:#b42318">❌ 오답</b> — 정답: ' + esc(r.answerText);
        $('plexp').textContent = r.explain;
        $('pllink').href = '/plsql/' + r.topicId;
        $('plexplain').hidden = false; $('plnext').hidden = false;
        $('plright').textContent = right; $('pltried').textContent = tried;
    }
    $('plstart').addEventListener('click', nextQ);
    $('plnext').addEventListener('click', nextQ);
    $('plcategory').addEventListener('change', () => { if (!$('plbox').hidden) nextQ(); });
    if (root.dataset.topic) nextQ();
})();

// ---- PL/SQL 실습장 ----
(function () {
    const root = document.getElementById('plab');
    if (!root) return;
    const $ = id => document.getElementById(id);
    const out = $('plresult');
    const buttons = () => root.querySelectorAll('.actions button');

    function el(tag, cls, text) {
        const e = document.createElement(tag);
        if (cls) e.className = cls;
        if (text !== undefined) e.textContent = text;
        return e;
    }
    function showError(msg) { out.innerHTML = ''; out.appendChild(el('div', 'err', msg)); }

    async function call(label, fn) {
        buttons().forEach(b => b.disabled = true);
        out.textContent = label;
        try { await fn(); } catch (e) { showError('서버 오류: ' + e.message); }
        finally { buttons().forEach(b => b.disabled = false); }
    }

    function renderUnits(results) {
        out.innerHTML = '';
        results.forEach(r => {
            const u = el('div', 'unit ' + (r.ok ? 'okk' : 'bad'));
            const h = el('div', 'unit-h');
            h.appendChild(el('span', 'st', (r.ok ? '✔ ' : '✖ ') + r.no + '번'));
            h.appendChild(el('span', 'tag', r.kind));
            h.appendChild(el('span', 'muted', r.elapsedMs + ' ms'));
            u.appendChild(h);
            u.appendChild(el('pre', 'sqlsrc', r.sql));
            u.appendChild(el('div', 'msg', r.message));
            if (r.compileErrors && r.compileErrors.length) u.appendChild(el('div', 'cerr', r.compileErrors.join('\n')));
            if (r.output && r.output.length) {
                u.appendChild(el('div', 'muted', '  DBMS_OUTPUT'));
                u.appendChild(el('pre', 'dbout', r.output.join('\n')));
            }
            if (r.columns && r.columns.length) {
                const box = el('div', 'out');
                renderResult(box, {ok: true, columns: r.columns, rows: r.rows, truncated: r.truncated, elapsedMs: r.elapsedMs});
                u.appendChild(box);
            }
            out.appendChild(u);
        });
    }

    $('plrun').addEventListener('click', () => call('실행 중…', async () => {
        const res = await postJson('/api/plab/run', {script: $('plscript').value});
        if (!res.ok) return showError(res.error);
        renderUnits(res.results);
    }));
    $('plvalidate').addEventListener('click', () => call('검증 중…', async () => {
        const res = await postJson('/api/plab/validate', {script: $('plscript').value});
        if (!res.ok) return showError(res.error);
        out.innerHTML = '';
        out.appendChild(el('div', 'note', '✅ 안전 규칙을 통과했습니다. 실행 단위 ' + res.units.length + '개 (실행은 하지 않았습니다)'));
        res.units.forEach(u => {
            const d = el('div', 'unit okk');
            const h = el('div', 'unit-h');
            h.appendChild(el('span', 'st', u.no + '번'));
            h.appendChild(el('span', 'tag', u.kind));
            d.appendChild(h);
            d.appendChild(el('pre', 'sqlsrc', u.sql));
            out.appendChild(d);
        });
    }));
    $('plobjects').addEventListener('click', () => call('조회 중…', async () => {
        const res = await (await fetch('/api/plab/objects')).json();
        if (!res.ok) return showError(res.error);
        out.innerHTML = '';
        if (!res.objects.length) return out.appendChild(el('div', 'note', '만들어 둔 PLAB_ 객체가 없습니다.'));
        renderResult(out, {ok: true, columns: ['TYPE', 'NAME', 'STATUS'], rows: res.objects.map(o => [o.type, o.name, o.status]), truncated: false, elapsedMs: 0});
    }));
    $('plcheck').addEventListener('click', () => call('점검 중…', async () => {
        const res = await (await fetch('/api/plab/check')).json();
        if (!res.ok) return showError(res.error);
        out.innerHTML = '';
        res.items.forEach(i => out.appendChild(el('div', i.ok ? 'note' : 'err', (i.ok ? '✅ ' : '❌ ') + i.name + ' — ' + i.detail)));
    }));
    $('plreset').addEventListener('click', () => {
        if (!confirm('PLAB_ 로 시작하는 모든 실습 객체(테이블, 프로시저, 트리거 등)를 삭제할까요?')) return;
        call('삭제 중…', async () => {
            const res = await postJson('/api/plab/reset', {});
            if (!res.ok) return showError(res.error);
            out.innerHTML = '';
            out.appendChild(el('div', 'note', res.dropped.length ? '삭제됨:\n' + res.dropped.join('\n') : '삭제할 객체가 없습니다.'));
        });
    });
    $('plload').addEventListener('change', async ev => {
        const id = ev.target.value;
        if (!id) return;
        const res = await (await fetch('/api/plsql/' + id + '/script')).json();
        if (res.ok) { $('plscript').value = res.script; $('plloaded').textContent = res.title; out.innerHTML = ''; }
    });
})();

// ---- 화면 설정 ----
(function () {
    const root = document.getElementById('settings');
    if (!root || !window.LabSettings) return;
    const LS = window.LabSettings;
    let s = LS.load();
    const $ = id => document.getElementById(id);
    const units = {uiSize: 'px', codeSize: 'px', lineHeight: '', contentWidth: 'px'};

    function sync() {
        ['theme', 'uiFont', 'codeFont'].forEach(k => {
            const sel = $('s-' + k);
            // 저장된 값이 목록에 없으면 첫 항목(기본)으로
            sel.value = s[k];
            if (sel.value !== s[k]) sel.selectedIndex = 0;
        });
        $('s-uiFontCustom').value = s.uiFontCustom || '';
        $('s-codeFontCustom').value = s.codeFontCustom || '';
        Object.keys(units).forEach(k => {
            $('s-' + k).value = s[k];
            $('v-' + k).textContent = s[k] + units[k];
        });
        $('s-accent').querySelectorAll('button').forEach(b => b.classList.toggle('on', b.dataset.c.toLowerCase() === String(s.accent).toLowerCase()));
        if ($('s-accentPick')) {
            $('s-accentPick').value = /^#[0-9a-fA-F]{6}$/.test(s.accent) ? s.accent : '#c74634';
            if (document.activeElement !== $('s-accentHex')) $('s-accentHex').value = s.accent;
        }
    }
    function change(k, v) {
        s[k] = v;
        LS.save(s);
        LS.apply(s);
        sync();
    }
    ['theme', 'uiFont', 'codeFont'].forEach(k => $('s-' + k).addEventListener('change', e => change(k, e.target.value)));
    ['uiFontCustom', 'codeFontCustom'].forEach(k => $('s-' + k).addEventListener('input', e => change(k, e.target.value)));
    Object.keys(units).forEach(k => $('s-' + k).addEventListener('input', e => change(k, Number(e.target.value))));
    $('s-accent').querySelectorAll('button').forEach(b => b.addEventListener('click', () => change('accent', b.dataset.c)));
    $('s-accentPick').addEventListener('input', e => { $('s-accentMsg').textContent = ''; change('accent', e.target.value); $('s-accentHex').value = e.target.value; });
    $('s-accentHex').addEventListener('input', e => {
        let v = e.target.value.trim();
        if (v && v[0] !== '#') v = '#' + v;
        if (/^#([0-9a-fA-F]{6}|[0-9a-fA-F]{3})$/.test(v)) {
            if (v.length === 4) v = '#' + v.slice(1).split('').map(c => c + c).join('');
            $('s-accentMsg').textContent = '';
            change('accent', v.toLowerCase());
        } else {
            $('s-accentMsg').textContent = '#RRGGBB 형식(예: #0ea5e9)으로 입력하세요.';
        }
    });
    $('s-accentHex').addEventListener('blur', () => sync());
    $('s-reset').addEventListener('click', () => {
        s = Object.assign({}, LS.DEFAULTS, {uiFontCustom: '', codeFontCustom: ''});
        LS.save(s);
        document.documentElement.removeAttribute('data-theme');
        LS.apply(s);
        sync();
    });
    sync();
})();

// ---- 실행계획의 Predicate(access / filter) 해설 ----
function explainPredicates(lines) {
    // 1) 단계(Id) → 연산 이름
    const ops = {};
    lines.forEach(l => {
        const m = l.match(/^\|\s*\*?\s*(\d+)\s*\|\s*(.*?)\s*\|/);
        if (m) ops[m[1]] = m[2].trim();
    });
    // 2) Predicate Information 구간 (긴 조건은 다음 줄로 이어짐)
    const start = lines.findIndex(l => l.startsWith('Predicate Information'));
    if (start < 0) return [];
    const preds = [];
    for (let i = start + 1; i < lines.length; i++) {
        const l = lines[i];
        if (/^-{5,}/.test(l.trim()) || !l.trim()) continue;
        if (/^(Note|Column Projection|Query Block|Outline|Hint)/.test(l.trim())) break;
        const m = l.match(/^\s*(\d+)\s*-\s*(access|filter)\((.*)$/);
        if (m) preds.push({id: m[1], kind: m[2], expr: m[3]});
        else if (preds.length) preds[preds.length - 1].expr += ' ' + l.trim();
    }
    return preds.map(p => {
        p.expr = p.expr.replace(/\)\s*$/, '');
        p.op = ops[p.id] || '';
        return Object.assign(p, describePredicate(p));
    });
}

function describePredicate(p) {
    const op = p.op.toUpperCase();
    const isIdx = /INDEX/.test(op) && !/TABLE ACCESS/.test(op);
    const isJoin = /HASH JOIN|MERGE JOIN|NESTED LOOPS/.test(op);
    const isTable = /TABLE ACCESS/.test(op);
    let level, what;
    if (p.kind === 'access') {
        level = 'ok';
        if (isIdx) what = '인덱스에서 이 조건으로 읽을 범위를 좁힙니다. 필요한 부분만 읽으므로 효율적입니다.';
        else if (isJoin) what = '조인 키 조건입니다. 이 값으로 상대 집합의 행을 찾아 연결합니다.';
        else if (isTable) what = '이 조건으로 행을 직접 찾아갑니다 (ROWID/클러스터 접근 등).';
        else what = '이 조건으로 데이터를 찾아갑니다. 읽을 범위를 줄이는 조건이라 좋은 신호입니다.';
    } else if (/TABLE ACCESS FULL/.test(op)) {
        level = 'warn';
        what = '테이블 전체를 읽으면서 행마다 검사해 버립니다. 읽는 양은 줄지 않으므로, 이 조건 컬럼에 인덱스를 만들면 access 로 바뀌어 읽는 양이 줄 수 있습니다.';
    } else if (/BY INDEX ROWID/.test(op)) {
        level = 'warn';
        what = '인덱스로 찾은 행을 테이블 블록까지 읽은 뒤에야 걸러냅니다. 이 컬럼을 인덱스에 포함하면 테이블 방문(랜덤 I/O)을 줄일 수 있습니다.';
    } else if (isIdx) {
        level = 'warn';
        what = '인덱스를 읽으면서 값을 확인하지만 읽는 범위를 좁히지는 못했습니다. 인덱스 컬럼 순서(선행 컬럼 조건 누락, 범위 조건 뒤의 컬럼)를 확인하세요.';
    } else if (/FILTER/.test(op)) {
        level = 'info';
        what = '상위 단계에서 조건을 행마다 검사하거나 서브쿼리를 반복 실행합니다.';
    } else {
        level = 'info';
        what = '읽은 행을 이 조건으로 걸러냅니다. 버려지는 행이 많다면 더 앞 단계에서 줄일 수 있는지 살펴보세요.';
    }
    const hints = [];
    if (/INTERNAL_FUNCTION\(/i.test(p.expr)) hints.push('INTERNAL_FUNCTION 은 컬럼이 암시적으로 형변환되고 있다는 뜻입니다. 컬럼과 비교값의 데이터 타입을 맞추세요.');
    if (/\b(UPPER|LOWER|TO_CHAR|TO_NUMBER|TO_DATE|SUBSTR|TRUNC|NVL|TRIM|REPLACE)\s*\(/i.test(p.expr)) hints.push('컬럼에 함수가 적용되어 일반 인덱스를 범위 조건으로 쓰지 못할 수 있습니다. 컬럼은 그대로 두고 값 쪽을 바꾸거나 함수 기반 인덱스를 고려하세요.');
    if (/LIKE\s+'%/i.test(p.expr)) hints.push("LIKE '%값' 처럼 앞에 와일드카드가 있으면 인덱스 범위를 좁힐 수 없습니다.");
    if (/\bOR\b/i.test(p.expr) && p.kind === 'filter') hints.push('OR 조건은 인덱스 범위를 좁히기 어렵습니다. UNION ALL 로 나누거나 IN 목록으로 바꿀 수 있는지 보세요.');
    if (/:B\d+|:\d+/.test(p.expr)) hints.push('바인드 변수가 쓰였습니다 (실제 값에 따라 필요한 행 수가 달라질 수 있습니다).');
    return {level, what, hints};
}

function renderPredicates(el, lines) {
    const preds = explainPredicates(lines || []);
    if (!preds.length) return;
    const wrap = document.createElement('div');
    wrap.className = 'preds';
    const h = document.createElement('h4');
    h.textContent = '🔎 조건(Predicate) 해설: access 와 filter';
    wrap.appendChild(h);
    const intro = document.createElement('div');
    intro.className = 'muted';
    intro.textContent = 'access = 데이터를 찾아가는 조건(읽는 양이 줄어듦) / filter = 읽은 뒤 걸러내는 조건(읽는 양은 그대로).';
    wrap.appendChild(intro);
    preds.forEach(p => {
        const d = document.createElement('div');
        d.className = 'predbox ' + p.level;
        const head = document.createElement('div');
        head.className = 'pred-h';
        const badge = document.createElement('span');
        badge.className = 'pbadge ' + p.kind;
        badge.textContent = p.kind;
        head.appendChild(badge);
        head.appendChild(document.createTextNode(' Id ' + p.id + (p.op ? ' · ' + p.op : '')));
        d.appendChild(head);
        const code = document.createElement('code');
        code.textContent = p.expr;
        d.appendChild(code);
        const w = document.createElement('div');
        w.textContent = p.what;
        d.appendChild(w);
        p.hints.forEach(t => {
            const hh = document.createElement('div');
            hh.className = 'phint';
            hh.textContent = '💡 ' + t;
            d.appendChild(hh);
        });
        wrap.appendChild(d);
    });
    el.appendChild(wrap);
}

// ---- 설치된 글꼴 감지 / 목록 추가 ----
(function () {
    const root = document.getElementById('settings');
    if (!root || !window.LabSettings) return;
    const $ = id => document.getElementById(id);
    const UI_CAND = ['Malgun Gothic', '맑은 고딕', 'Noto Sans KR', 'Noto Sans CJK KR', 'NanumGothic', 'Nanum Gothic', '나눔고딕',
        'NanumBarunGothic', '나눔바른고딕', 'Pretendard', 'Spoqa Han Sans Neo', 'IBM Plex Sans KR', 'Apple SD Gothic Neo',
        'Source Han Sans K', 'Segoe UI', 'Gulim', '굴림', 'Dotum', '돋움', 'Batang', '바탕', 'Gungsuh', '궁서', 'Nanum Myeongjo', 'NanumMyeongjo', '나눔명조', 'NanumSquare', '나눔스퀘어', 'NanumSquareNeo', 'NanumSquare Neo', 'NanumSquareRound', '나눔스퀘어라운드',
        'NanumBarunpen', '나눔바른펜', 'Nanum Pen Script', 'Nanum Brush Script', 'MaruBuri', '마루 부리',
        'Arial', 'Verdana', 'Tahoma', 'Trebuchet MS', 'Calibri', 'Roboto', 'Helvetica Neue', 'Helvetica', 'Georgia', 'Times New Roman'];
    const CODE_CAND = ['Consolas', 'D2Coding', 'D2Coding ligature', 'NanumGothicCoding', 'Nanum Gothic Coding', 'Cascadia Mono',
        'Cascadia Code', 'JetBrains Mono', 'Fira Code', 'Fira Mono', 'Source Code Pro', 'Roboto Mono', 'IBM Plex Mono', 'Hack',
        'Ubuntu Mono', 'Menlo', 'Monaco', 'SF Mono', 'Lucida Console', 'Courier New', 'DejaVu Sans Mono', 'Noto Sans Mono'];

    // 글꼴 설치 여부: 같은 문자열의 폭이 기본 글꼴(monospace/serif/sans-serif)과 다르면 설치된 것
    const canvas = document.createElement('canvas');
    const ctx = canvas.getContext('2d');
    const TEXT = 'mmmmmmmmmmlliWWWw0O가나다라마바사@#{}ABCabc';
    const BASE = ['monospace', 'serif', 'sans-serif'];
    function width(font) { ctx.font = '72px ' + font; return ctx.measureText(TEXT).width; }
    const baseW = BASE.map(b => width(b));
    function installed(name) {
        if (document.fonts && document.fonts.check) {
            // check() 는 미설치 글꼴도 true 를 줄 수 있어 폭 비교를 주로 사용
        }
        return BASE.some((b, i) => width('"' + name + '", ' + b) !== baseW[i]);
    }

    function fontValue(name, kind) {
        return kind === 'code' ? '"' + name + '", Consolas, monospace'
            : '"' + name + '", "Malgun Gothic", system-ui, sans-serif';
    }
    function ensureGroup(sel, label) {
        let g = sel.querySelector('optgroup[data-dyn="' + label + '"]');
        if (!g) {
            g = document.createElement('optgroup');
            g.label = label;
            g.dataset.dyn = label;
            sel.appendChild(g);
        }
        return g;
    }
    function hasValue(sel, v) { return Array.from(sel.options).some(o => o.value === v); }
    function addOption(sel, name, kind, label) {
        const v = fontValue(name, kind);
        if (hasValue(sel, v)) return false;
        // 이미 같은 글꼴을 첫 번째로 쓰는 기본 항목이 있으면 중복 추가하지 않음
        if (Array.from(sel.options).some(o => o.value.indexOf('"' + name + '"') === 0)) return false;
        const o = document.createElement('option');
        o.value = v;
        o.textContent = name;
        ensureGroup(sel, label).appendChild(o);
        return true;
    }
    function markStatic(sel, kind) {
        // 기본 제공 항목에 설치 여부 표시
        Array.from(sel.options).forEach(o => {
            if (o.parentNode.tagName === 'OPTGROUP' && o.parentNode.dataset.dyn) return;
            const first = (o.value.match(/^\s*"?([^",]+)"?/) || [])[1];
            if (!first || /^(system-ui|monospace|-apple-system)$/.test(first)) return;
            const ok = installed(first);
            if (!/\((설치됨|미설치)\)/.test(o.textContent)) o.textContent += ok ? ' ✓' : ' (미설치)';
        });
    }
    function fillDatalist(names) {
        const dl = $('fontlist');
        const have = new Set(Array.from(dl.options).map(o => o.value));
        names.forEach(n => {
            if (have.has(n)) return;
            const o = document.createElement('option');
            o.value = n;
            dl.appendChild(o);
        });
    }
    function ensureSaved() {
        // 저장된 값이 목록에 없으면(이전에 불러온 글꼴 등) 항목을 만들어 둔다
        const s = window.LabSettings.load();
        [['uiFont', 'ui'], ['codeFont', 'code']].forEach(([k, kind]) => {
            const sel = $('s-' + k);
            if (s[k] && !hasValue(sel, s[k])) {
                const name = (s[k].match(/^\s*"?([^",]+)"?/) || [])[1] || s[k];
                const o = document.createElement('option');
                o.value = s[k];
                o.textContent = name + ' (저장된 설정)';
                ensureGroup(sel, '저장된 글꼴').appendChild(o);
            }
        });
    }
    function refreshSelects() {
        ensureSaved();
        // 설정 스크립트(위 IIFE)가 select 값을 다시 맞추도록 change 없이 값만 복원
        const s = window.LabSettings.load();
        ['uiFont', 'codeFont'].forEach(k => { if (hasValue($('s-' + k), s[k])) $('s-' + k).value = s[k]; });
    }

    // 1) 자주 쓰는 글꼴 자동 감지
    markStatic($('s-uiFont'), 'ui');
    markStatic($('s-codeFont'), 'code');
    const foundUi = UI_CAND.filter(installed);
    const foundCode = CODE_CAND.filter(installed);
    foundUi.forEach(n => addOption($('s-uiFont'), n, 'ui', '이 PC 에서 감지된 글꼴'));
    foundCode.forEach(n => addOption($('s-codeFont'), n, 'code', '이 PC 에서 감지된 글꼴'));
    fillDatalist(foundUi.concat(foundCode));
    refreshSelects();
    $('fontscan-status').textContent = '자동 감지: 본문용 ' + foundUi.length + '개, 코드용 ' + foundCode.length + '개 글꼴을 찾았습니다.'
        + (foundUi.length ? ' (' + foundUi.slice(0, 8).join(', ') + (foundUi.length > 8 ? ' …' : '') + ')' : '');

    // 2) PC 의 모든 글꼴 (Local Font Access API)
    $('fontscan-all').addEventListener('click', async () => {
        const st = $('fontscan-status');
        if (!window.queryLocalFonts) {
            st.textContent = '이 브라우저는 전체 글꼴 조회를 지원하지 않습니다 (Chrome/Edge 에서 사용 가능). 위의 자동 감지 목록을 사용하거나 글꼴 이름을 직접 입력하세요.';
            return;
        }
        try {
            st.textContent = '글꼴을 불러오는 중… (권한 요청이 뜨면 허용)';
            const list = await window.queryLocalFonts();
            const fams = Array.from(new Set(list.map(f => f.family))).sort((a, b) => a.localeCompare(b, 'ko'));
            const mono = n => /mono|code|consol|courier|coding|menlo|monaco|d2coding|hack/i.test(n);
            let n1 = 0, n2 = 0;
            fams.forEach(n => {
                if (addOption($('s-uiFont'), n, 'ui', 'PC 의 모든 글꼴')) n1++;
                if (mono(n) && addOption($('s-codeFont'), n, 'code', 'PC 의 고정폭 글꼴')) n2++;
            });
            fillDatalist(fams);
            refreshSelects();
            st.textContent = 'PC 글꼴 ' + fams.length + '종을 불러왔습니다. 본문 글꼴 목록 하단의 "PC 의 모든 글꼴", 코드 글꼴 목록의 "PC 의 고정폭 글꼴"에서 고르세요. '
                + '(고정폭이 아닌 글꼴은 "직접 입력" 칸에서 이름을 고르면 코드에도 쓸 수 있습니다.)';
        } catch (e) {
            st.textContent = '글꼴을 불러오지 못했습니다: ' + (e && e.message ? e.message : e) + ' (권한을 거부했거나 보안 설정으로 막혀 있을 수 있습니다.)';
        }
    });
})();

// ---- 네이버 무료 글꼴 안내 ----
(function () {
    const root = document.getElementById('settings');
    if (!root || !window.LabSettings) return;
    const $ = id => document.getElementById(id);
    const NAVER = [
        ['나눔고딕', ['NanumGothic', 'Nanum Gothic', '나눔고딕'], '본문용 고딕 (가장 널리 쓰임)'],
        ['나눔바른고딕', ['NanumBarunGothic', 'Nanum Barun Gothic', '나눔바른고딕'], '획이 또렷한 본문용 고딕'],
        ['나눔스퀘어 / 네오 / 라운드', ['NanumSquare', 'NanumSquareNeo', 'NanumSquare Neo', 'NanumSquareRound', '나눔스퀘어'], '제목·UI 용 정사각 틀 고딕'],
        ['나눔명조', ['NanumMyeongjo', 'Nanum Myeongjo', '나눔명조'], '본문용 명조'],
        ['마루 부리', ['MaruBuri', 'Maru Buri', '마루 부리'], '부리(세리프) 본문 글꼴'],
        ['나눔바른펜', ['NanumBarunpen', 'Nanum Barunpen', '나눔바른펜'], '펜글씨 느낌'],
        ['나눔손글씨 (펜/붓)', ['Nanum Pen Script', 'Nanum Brush Script'], '손글씨'],
        ['나눔고딕코딩', ['NanumGothicCoding', 'Nanum Gothic Coding', '나눔고딕코딩'], '코드용 고정폭 글꼴 (SQL 편집창에 추천)']
    ];
    const cv = document.createElement('canvas').getContext('2d');
    const T = 'mmmmmmmmmmlliWWWw0O가나다라마바사@#{}ABCabc';
    const base = ['monospace', 'serif', 'sans-serif'];
    const w = f => { cv.font = '72px ' + f; return cv.measureText(T).width; };
    const bw = base.map(w);
    const has = n => base.some((b, i) => w('"' + n + '", ' + b) !== bw[i]);
    const ul = $('naver-list');
    let n = 0;
    NAVER.forEach(([title, names, desc]) => {
        const ok = names.some(has);
        if (ok) n++;
        const li = document.createElement('li');
        li.textContent = (ok ? '✅ ' : '▫ ') + title + ' — ' + desc + (ok ? ' (이 PC 에 설치됨)' : ' (미설치)');
        ul.appendChild(li);
    });
    $('naver-status').textContent = n ? '이 PC 에서 ' + n + '종류의 네이버 글꼴이 감지되었습니다. 위 글꼴 목록의 "네이버 무료 글꼴" 그룹에서 선택하세요.'
        : '설치된 네이버 글꼴이 감지되지 않았습니다. 설치하거나, 아래 "인터넷에서 불러오기"를 켜면 나눔고딕·나눔고딕코딩·나눔명조·나눔손글씨를 바로 쓸 수 있습니다.';
    const cb = $('s-webFonts');
    cb.checked = !!window.LabSettings.load().webFonts;
    cb.addEventListener('change', () => {
        const s = window.LabSettings.load();
        s.webFonts = cb.checked;
        window.LabSettings.save(s);
        window.LabSettings.apply(s);
    });
})();

// ---- 네이버 글꼴 정확히 찾기 (Local Font Access API) ----
(function () {
    const root = document.getElementById('settings');
    if (!root || !window.LabSettings) return;
    const $ = id => document.getElementById(id);
    const norm = s => String(s).toLowerCase().replace(/[\s_\-]/g, '');
    const NAVER_RE = /nanum|나눔|maru\s?buri|마루|naver|네이버/i;

    function hasValue(sel, v) { return Array.from(sel.options).some(o => o.value === v); }
    function group(sel, label) {
        let g = sel.querySelector('optgroup[data-dyn="' + label + '"]');
        if (!g) { g = document.createElement('optgroup'); g.label = label; g.dataset.dyn = label; sel.appendChild(g); }
        return g;
    }

    async function exactScan(askPermission) {
        const st = $('naver-found');
        if (!window.queryLocalFonts) {
            st.textContent = '이 브라우저는 PC 글꼴 직접 조회를 지원하지 않습니다 (Chrome / Edge 에서 사용 가능). 지금 쓰는 브라우저가 Firefox, Safari, Whale 등이라면 Chrome/Edge 로 열어 보세요. '
                + '또는 PowerShell 로 실제 글꼴 이름을 확인한 뒤 위의 "본문/코드 글꼴 직접 입력" 칸에 그 이름을 넣으세요.';
            return;
        }
        try {
            st.textContent = '조회 중… (브라우저가 권한을 물으면 "허용")';
            const list = await window.queryLocalFonts();
            const fams = Array.from(new Set(list.filter(f => NAVER_RE.test(f.family) || NAVER_RE.test(f.fullName || '')).map(f => f.family)))
                .sort((a, b) => a.localeCompare(b, 'ko'));
            if (!fams.length) {
                st.innerHTML = '이 브라우저가 보는 PC 글꼴 ' + new Set(list.map(f => f.family)).size + '종 중에 이름에 "나눔/Nanum/마루"가 들어간 글꼴이 <b>없습니다</b>. '
                    + '설치 직후라면 <b>브라우저를 완전히 종료</b>(모든 창 닫기)했다가 다시 열어 보세요. 또는 "나만 사용" 설치(사용자 글꼴)와 "모든 사용자용" 설치 중 어느 쪽인지 확인해 보세요.';
                return;
            }
            st.textContent = '발견된 네이버 글꼴(실제 등록 이름): ' + fams.join(', ');
            const keys = fams.map(norm);
            // 1) 안내 목록 갱신
            Array.from($('naver-list').children).forEach(li => {
                const names = (li.dataset.names || '').split('|').filter(Boolean).map(norm);
                const hit = names.some(n => keys.some(k => k.indexOf(n) >= 0 || n.indexOf(k) >= 0));
                if (hit) li.textContent = li.textContent.replace(/^[✅▫] /, '✅ ').replace(/\((이 PC 에 설치됨|미설치)\)/, '(설치됨 · 직접 조회로 확인)');
            });
            // 2) 정적 항목: 실제 이름을 맨 앞에 넣어 적용되게 한다
            ['s-uiFont', 's-codeFont'].forEach(id => {
                const sel = $(id);
                Array.from(sel.querySelectorAll('optgroup[data-static="naver"] option')).forEach(o => {
                    const first = (o.value.match(/^\s*"?([^",]+)"?/) || [])[1] || '';
                    const real = fams.find(f => { const k = norm(f), n = norm(first); return k.indexOf(n) >= 0 || n.indexOf(k) >= 0; });
                    if (real && o.value.indexOf('"' + real + '"') !== 0) {
                        o.value = '"' + real + '", ' + o.value;
                        o.textContent = o.textContent.replace(' (미설치)', '') + ' ✓';
                    } else if (real) {
                        o.textContent = o.textContent.replace(' (미설치)', '') + ' ✓';
                    }
                });
            });
            // 3) 정적 목록에 없는 실제 글꼴(예: Variable 버전, 굵기별 이름)은 별도 그룹으로 추가
            fams.forEach(f => {
                const mono = /coding|mono|코딩/i.test(f);
                const sels = mono ? [$('s-codeFont'), $('s-uiFont')] : [$('s-uiFont')];
                sels.forEach(sel => {
                    const v = sel === $('s-codeFont') ? '"' + f + '", Consolas, monospace' : '"' + f + '", "Malgun Gothic", system-ui, sans-serif';
                    if (hasValue(sel, v)) return;
                    if (Array.from(sel.options).some(o => o.value.indexOf('"' + f + '"') === 0)) return;
                    const o = document.createElement('option');
                    o.value = v; o.textContent = f + ' (PC 감지)';
                    group(sel, '네이버 글꼴 (PC 감지)').appendChild(o);
                });
            });
            // 저장된 선택이 있으면 select 에 다시 반영
            const cur = window.LabSettings.load();
            ['uiFont', 'codeFont'].forEach(k => { if (hasValue($('s-' + k), cur[k])) $('s-' + k).value = cur[k]; });
        } catch (e) {
            st.textContent = '조회하지 못했습니다: ' + (e && e.message ? e.message : e) + ' (권한을 거부했거나 보안 설정으로 막혀 있을 수 있습니다.)';
        }
    }

    // 안내 목록에서 각 항목의 후보 이름을 data 로 달아 둔다 (li 가 만들어진 뒤)
    const NAME_MAP = {
        '나눔고딕': ['NanumGothic', 'Nanum Gothic', '나눔고딕'], '나눔바른고딕': ['NanumBarunGothic', '나눔바른고딕'],
        '나눔스퀘어 / 네오 / 라운드': ['NanumSquare', 'NanumSquareNeo', 'NanumSquareRound', '나눔스퀘어'], '나눔명조': ['NanumMyeongjo', '나눔명조'],
        '마루 부리': ['MaruBuri', '마루부리'], '나눔바른펜': ['NanumBarunpen', '나눔바른펜'],
        '나눔손글씨 (펜/붓)': ['NanumPenScript', 'NanumBrushScript', '나눔손글씨'], '나눔고딕코딩': ['NanumGothicCoding', '나눔고딕코딩']
    };
    Array.from($('naver-list').children).forEach(li => {
        const title = Object.keys(NAME_MAP).find(k => li.textContent.indexOf(k) >= 0);
        if (title) li.dataset.names = NAME_MAP[title].join('|');
    });

    $('naver-exact').addEventListener('click', () => exactScan(true));
    // 이미 권한을 허용한 적이 있으면 자동으로 정확히 조회
    if (navigator.permissions && navigator.permissions.query && window.queryLocalFonts) {
        navigator.permissions.query({name: 'local-fonts'}).then(r => { if (r.state === 'granted') exactScan(false); }).catch(() => {});
    }
})();

// ---- 이론 정리: 주제 아래 확인 퀴즈 ----
(function () {
    document.querySelectorAll('.tquiz').forEach(box => {
        const answer = Number(box.dataset.answer);
        const btns = box.querySelectorAll('.choices button');
        btns.forEach(b => b.addEventListener('click', () => {
            const picked = Number(b.dataset.i);
            btns.forEach(x => {
                x.disabled = true;
                if (Number(x.dataset.i) === answer) x.classList.add('right');
            });
            if (picked !== answer) b.classList.add('wrong');
            const ex = box.querySelector('.explain');
            ex.hidden = false;
            ex.querySelector('.verdict').textContent = picked === answer ? '정답입니다.' : '오답입니다.';
        }));
    });
})();

// ---- 용어 사전: 검색 / 분류 필터 / 관련 용어 이동 ----
(function () {
    const list = document.getElementById('gl-list');
    if (!list) return;
    const q = document.getElementById('gl-q'), cnt = document.getElementById('gl-count'), empty = document.getElementById('gl-empty');
    const items = Array.from(list.querySelectorAll('details.gloss'));
    let cat = '';
    const norm = s => s.toLowerCase().replace(/\s+/g, '');
    items.forEach(d => { d._text = norm(d.textContent); });
    function apply() {
        const k = norm(q.value);
        let n = 0;
        items.forEach(d => {
            const ok = (!cat || d.dataset.cat === cat) && (!k || d._text.includes(k));
            d.hidden = !ok;
            if (ok) n++;
        });
        cnt.textContent = n + ' / ' + items.length + '개';
        empty.hidden = n > 0;
    }
    q.addEventListener('input', apply);
    document.querySelectorAll('#gl-cats .chipbtn').forEach(b => b.addEventListener('click', () => {
        cat = b.dataset.cat;
        document.querySelectorAll('#gl-cats .chipbtn').forEach(x => x.classList.toggle('on', x === b));
        apply();
    }));
    list.addEventListener('click', e => {
        const a = e.target.closest('.gl-link');
        if (!a) return;
        e.preventDefault();
        const target = items.find(d => d.dataset.term === a.dataset.go);
        if (!target) { q.value = a.dataset.go; apply(); return; }
        q.value = ''; cat = '';
        document.querySelectorAll('#gl-cats .chipbtn').forEach(x => x.classList.toggle('on', x.dataset.cat === ''));
        apply();
        target.open = true;
        target.classList.add('flash');
        target.scrollIntoView({block: 'center'});
        setTimeout(() => target.classList.remove('flash'), 1500);
    });
    apply();
})();

// ---- 용어 사전: 실습 SQL 입력창을 내용 길이에 맞게 자동으로 키움 ----
(function () {
    const fit = ta => { ta.style.height = 'auto'; ta.style.height = (ta.scrollHeight + 4) + 'px'; };
    document.querySelectorAll('details.gloss').forEach(d => {
        d.addEventListener('toggle', () => { if (d.open) d.querySelectorAll('.gdemo textarea.sql').forEach(fit); });
    });
    document.querySelectorAll('.gdemo textarea.sql').forEach(ta => { ta.addEventListener('input', () => fit(ta)); fit(ta); });
    document.addEventListener('click', ev => {   // ↺ 원래대로 후에도 맞춤
        if (ev.target.closest('.gdemo button.reset')) setTimeout(() => ev.target.closest('.example').querySelectorAll('textarea.sql').forEach(fit), 0);
    });
})();
