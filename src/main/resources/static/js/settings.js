/* 사용자 설정(글꼴/크기/테마)을 localStorage 에 저장하고 모든 화면에 적용한다. */
(function () {
    var KEY = 'labSettings';
    var DEFAULTS = {
        uiFont: '"Malgun Gothic", "Apple SD Gothic Neo", system-ui, sans-serif',
        uiFontCustom: '',
        codeFont: 'Consolas, "D2Coding", monospace',
        codeFontCustom: '',
        uiSize: 16, codeSize: 14, lineHeight: 1.6, contentWidth: 980,
        theme: 'light', accent: '#c74634', webFonts: false
    };
    var ACCENT_SOFT = {'#c74634': '#fdeceb', '#2563eb': '#e8f0ff', '#168a55': '#e5f6ed', '#7c3aed': '#f0e9ff', '#374151': '#eceef2'};

    function load() {
        var s = {};
        try { s = JSON.parse(localStorage.getItem(KEY) || '{}') || {}; } catch (e) { s = {}; }
        var o = {};
        for (var k in DEFAULTS) o[k] = (s[k] !== undefined && s[k] !== null && s[k] !== '') || k.indexOf('Custom') > 0 ? s[k] : DEFAULTS[k];
        for (k in DEFAULTS) if (o[k] === undefined) o[k] = DEFAULTS[k];
        return o;
    }
    function save(s) { try { localStorage.setItem(KEY, JSON.stringify(s)); } catch (e) { /* 저장 불가 환경은 무시 */ } }

    function quote(name) {
        name = (name || '').trim();
        if (!name) return '';
        return /[,"']/.test(name) ? name : '"' + name + '"';
    }
    function hex2rgb(h) {
        h = String(h || '').replace('#', '');
        if (h.length === 3) h = h.split('').map(function (c) { return c + c; }).join('');
        if (!/^[0-9a-fA-F]{6}$/.test(h)) return null;
        return [parseInt(h.substr(0, 2), 16), parseInt(h.substr(2, 2), 16), parseInt(h.substr(4, 2), 16)];
    }
    function mix(rgb, base, a) {   // base 쪽으로 a(0~1) 만큼 섞기
        return '#' + rgb.map(function (v, i) {
            var x = Math.round(v * (1 - a) + base[i] * a);
            return ('0' + x.toString(16)).slice(-2);
        }).join('');
    }
    function lum(rgb) {
        var c = rgb.map(function (v) { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); });
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }
    function apply(s) {
        s = s || load();
        var r = document.documentElement, st = r.style;
        var ui = s.uiFontCustom && s.uiFontCustom.trim() ? quote(s.uiFontCustom) + ', ' + s.uiFont : s.uiFont;
        var code = s.codeFontCustom && s.codeFontCustom.trim() ? quote(s.codeFontCustom) + ', ' + s.codeFont : s.codeFont;
        st.setProperty('--font-ui', ui);
        st.setProperty('--font-code', code);
        st.setProperty('--fs-ui', s.uiSize + 'px');
        st.setProperty('--fs-code', s.codeSize + 'px');
        st.setProperty('--lh', String(s.lineHeight));
        st.setProperty('--content-w', s.contentWidth + 'px');
        var rgb = hex2rgb(s.accent) || hex2rgb(DEFAULTS.accent);
        st.setProperty('--accent', s.accent && hex2rgb(s.accent) ? s.accent : DEFAULTS.accent);
        st.setProperty('--accent-soft', mix(rgb, [255, 255, 255], 0.9));
        // 강조색 위 글자색: 밝은 색이면 어둡게, 어두운 색이면 흰색
        st.setProperty('--on-accent', lum(rgb) > 0.5 ? '#111827' : '#ffffff');
        var link = document.getElementById('lab-webfonts');
        if (s.webFonts && !link) {
            link = document.createElement('link');
            link.id = 'lab-webfonts';
            link.rel = 'stylesheet';
            link.href = 'https://fonts.googleapis.com/css2?family=Nanum+Gothic&family=Nanum+Gothic+Coding&family=Nanum+Myeongjo&family=Nanum+Pen+Script&family=Nanum+Brush+Script&display=swap';
            document.head.appendChild(link);
        } else if (!s.webFonts && link) {
            link.remove();
        }
        var theme = s.theme;
        if (theme === 'system') theme = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
        r.setAttribute('data-theme', theme);
        if (theme === 'dark') {
            st.setProperty('--accent-soft', mix(rgb, [17, 24, 39], 0.78));
            // 어두운 배경에서 링크·강조 글자가 흐려 보이지 않도록 강조색을 밝게 보정
            var tx = rgb, k = 0;
            while (lum(tx) < 0.30 && k < 10) { tx = hex2rgb(mix(tx, [255, 255, 255], 0.12)); k++; }
            st.setProperty('--accent-text', '#' + tx.map(function (v) { return ('0' + v.toString(16)).slice(-2); }).join(''));
        } else {
            st.removeProperty('--accent-text');
        }
    }
    window.LabSettings = {load: load, save: save, apply: apply, DEFAULTS: DEFAULTS, ACCENT_SOFT: ACCENT_SOFT};
    apply(load());
})();
